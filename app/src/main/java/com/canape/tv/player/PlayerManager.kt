package com.canape.tv.player

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Un seul ExoPlayer pour toute la session : on le réutilise à chaque zapping
 * (pas de recréation de décodeur ni de connexion HTTP), ce qui accélère le changement de chaîne.
 */
@OptIn(UnstableApi::class)
class PlayerManager(context: Context, http: OkHttpClient) {

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private val _buffering = MutableStateFlow(false)
    val buffering: StateFlow<Boolean> = _buffering

    private val _ended = MutableStateFlow(false)
    /** Fin d'un film ou d'un épisode (sert à enchaîner l'épisode suivant). */
    val ended: StateFlow<Boolean> = _ended

    private val _readyCount = MutableStateFlow(0)
    /** Incrémenté à chaque démarrage réussi d'un flux (sert à effacer la marque « chaîne en panne »). */
    val readyCount: StateFlow<Int> = _readyCount

    val player: ExoPlayer
    private val handler = Handler(Looper.getMainLooper())
    private var retries = 0
    private var currentUrl: String? = null
    private var live = false

    // Surveillance du direct
    private var started = false      // une image a déjà été affichée sur ce flux
    private var stuckTicks = 0
    private var healthyTicks = 0
    private var lastPosition = 0L
    private val watchdog = object : Runnable {
        override fun run() {
            checkLive()
            handler.postDelayed(this, TICK_MS)
        }
    }

    init {
        val dataSource = OkHttpDataSource.Factory(
            // Un flux muet est abandonné au bout de 15 s ; les listes, elles, peuvent se faire attendre une minute.
            http.newBuilder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build(),
        ).setUserAgent("Canape/0.7 (Android TV)")

        // TS : démarre sur la première image disponible plutôt que d'attendre une image clé.
        val extractors = DefaultExtractorsFactory()
            .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES)

        // Tampon court au démarrage = zapping rapide ; tampon long ensuite = moins de coupures.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 50_000,
                /* bufferForPlaybackMs = */ 800,
                /* bufferForPlaybackAfterRebufferMs = */ 2_500,
            )
            // Sans plafond, une chaîne 4K remplissait à elle seule la mémoire d'un petit Fire TV Stick.
            .setTargetBufferBytes(if (smallMemory(context)) 32 * 1024 * 1024 else 64 * 1024 * 1024)
            .build()

        player = ExoPlayer.Builder(context)
            .setRenderersFactory(DefaultRenderersFactory(context).setEnableDecoderFallback(true))
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource, extractors))
            .setLoadControl(loadControl)
            .build()

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                _buffering.value = state == Player.STATE_BUFFERING
                _ended.value = state == Player.STATE_ENDED && !live
                if (state == Player.STATE_READY) {
                    _error.value = null
                    started = true
                    if (!live) retries = 0 // en direct, il faut d'abord que l'image tienne (voir checkLive)
                    _readyCount.value += 1
                }
                // Le serveur a fermé un flux en direct : sans relance, la dernière image restait figée.
                if (state == Player.STATE_ENDED && live) relaunch("La chaîne s'est interrompue")
            }

            override fun onPlayerError(error: PlaybackException) {
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    // Flux direct en retard : on se recale sur le direct.
                    player.seekToDefaultPosition()
                    player.prepare()
                    return
                }
                // Direct : relances automatiques, plus nombreuses pour une coupure réseau que pour un refus du serveur.
                if (live && retries < (if (isNetwork(error)) MAX_LIVE_RETRIES else 2)) { relaunch("Connexion au flux impossible"); return }
                // Film : coupure réseau passagère : deux nouvelles tentatives automatiques.
                val url = currentUrl
                if (url != null && !live && retries < 2) {
                    retries++
                    handler.postDelayed({ if (currentUrl == url) { player.prepare() } }, 1_500L * retries)
                    return
                }
                _error.value = when (error.errorCode) {
                    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "Le serveur refuse ce flux (chaîne hors ligne ou trop de connexions)"
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Connexion au flux impossible"
                    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> "Format vidéo non pris en charge par cet appareil"
                    else -> "Lecture impossible (${error.errorCodeName})"
                }
            }
        })
    }

    /**
     * Le direct avance-t-il vraiment ? Une image figée plus de 10 s (20 s au démarrage) est relancée d'elle-même,
     * au lieu d'attendre que l'on change de chaîne.
     */
    private fun checkLive() {
        if (!live || currentUrl == null || _error.value != null || !player.playWhenReady) return
        val position = player.currentPosition
        val stuck = player.playbackState == Player.STATE_BUFFERING ||
            (player.playbackState == Player.STATE_READY && position == lastPosition)
        lastPosition = position
        if (!stuck) {
            stuckTicks = 0
            if (++healthyTicks >= HEALTHY_TICKS) retries = 0
            return
        }
        healthyTicks = 0
        if (++stuckTicks * TICK_MS >= (if (started) 10_000 else 20_000)) relaunch("La chaîne ne répond plus")
    }

    /** Reprend le direct depuis le début, un peu plus tard à chaque échec, puis abandonne avec [message]. */
    private fun relaunch(message: String) {
        val url = currentUrl ?: return
        stuckTicks = 0; healthyTicks = 0
        if (retries >= MAX_LIVE_RETRIES) { player.stop(); _error.value = message; return }
        retries++
        handler.postDelayed({ if (currentUrl == url) open(url, 0) }, 1_000L * (retries - 1) + 200)
    }

    private fun isNetwork(e: PlaybackException) = e.errorCode in 2000..2999 &&
        e.errorCode != PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS || e.errorCode == PlaybackException.ERROR_CODE_TIMEOUT

    private fun smallMemory(context: Context): Boolean {
        val info = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        return info.totalMem < 1_700_000_000L
    }

    /**
     * Lance [url] à [startMs]. Si ce flux tourne déjà (aperçu → plein écran), on le garde tel quel sauf si [force].
     * [live] : flux en direct, surveillé et relancé tout seul.
     */
    fun play(url: String, force: Boolean = false, live: Boolean = false, startMs: Long = 0) {
        if (!force && url == currentUrl && player.playbackState != Player.STATE_IDLE && _error.value == null) {
            player.playWhenReady = true
            return
        }
        _error.value = null
        _ended.value = false
        this.live = live
        retries = 0; started = false; stuckTicks = 0; healthyTicks = 0
        currentUrl = url
        handler.removeCallbacksAndMessages(null)
        open(url, startMs)
        player.playWhenReady = true
        if (live) handler.postDelayed(watchdog, TICK_MS)
    }

    private fun open(url: String, startMs: Long) {
        val item = MediaItem.Builder()
            .setUri(url)
            .apply { if (url.endsWith(".m3u8")) setMimeType(MimeTypes.APPLICATION_M3U8) }
            .build()
        if (startMs > 0) player.setMediaItem(item, startMs) else player.setMediaItem(item)
        player.prepare()
    }

    fun stop() {
        currentUrl = null
        handler.removeCallbacksAndMessages(null)
        player.stop()
        player.clearMediaItems()
    }

    fun release() {
        handler.removeCallbacksAndMessages(null)
        player.release()
    }

    private companion object {
        const val TICK_MS = 2_000L
        const val HEALTHY_TICKS = 10 // 20 s sans accroc
        const val MAX_LIVE_RETRIES = 4
    }
}
