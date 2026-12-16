package com.canape.tv.player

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

    init {
        val dataSource = OkHttpDataSource.Factory(http).setUserAgent("Canape/0.7 (Android TV)")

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
            .build()

        player = ExoPlayer.Builder(context)
            .setRenderersFactory(DefaultRenderersFactory(context).setEnableDecoderFallback(true))
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource, extractors))
            .setLoadControl(loadControl)
            .build()

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                _buffering.value = state == Player.STATE_BUFFERING
                _ended.value = state == Player.STATE_ENDED
                if (state == Player.STATE_READY) { _error.value = null; retries = 0; _readyCount.value += 1 }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    // Flux direct en retard : on se recale sur le direct.
                    player.seekToDefaultPosition()
                    player.prepare()
                    return
                }
                // Coupure réseau passagère : deux nouvelles tentatives automatiques.
                val url = currentUrl
                if (url != null && retries < 2) {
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

    /** Lance [url]. Si ce flux tourne déjà (aperçu → plein écran), on le garde tel quel sauf si [force]. */
    fun play(url: String, force: Boolean = false) {
        if (!force && url == currentUrl && player.playbackState != Player.STATE_IDLE && _error.value == null) {
            player.playWhenReady = true
            return
        }
        _error.value = null
        _ended.value = false
        retries = 0
        currentUrl = url
        handler.removeCallbacksAndMessages(null)
        val item = MediaItem.Builder()
            .setUri(url)
            .apply { if (url.endsWith(".m3u8")) setMimeType(MimeTypes.APPLICATION_M3U8) }
            .build()
        player.setMediaItem(item)
        player.prepare()
        player.playWhenReady = true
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
}
