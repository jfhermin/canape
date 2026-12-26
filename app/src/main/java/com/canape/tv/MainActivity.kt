package com.canape.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.viewModels
import androidx.tv.material3.Text
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.allowRgb565
import com.canape.tv.ui.ActionSheet
import com.canape.tv.ui.Icons
import com.canape.tv.ui.SheetAction
import com.canape.tv.ui.AppTheme
import com.canape.tv.ui.PinDialog
import com.canape.tv.ui.PremiumDialog
import com.canape.tv.ui.ToastHost
import com.canape.tv.ui.hhmm
import com.canape.tv.ui.CrashScreen
import com.canape.tv.ui.HomeScreen
import com.canape.tv.ui.LivePlayerScreen
import com.canape.tv.ui.LoginScreen
import com.canape.tv.ui.SeriesDetailScreen
import com.canape.tv.ui.VodPlayerScreen
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashReporter.install(this)
        installImageLoader()
        setContent { AppTheme { App(vm) } }
    }

    /**
     * Images : logos de serveurs éteints vite abandonnés, deux décodages à la fois et mémoire bornée,
     * pour que le défilement des affiches reste fluide.
     */
    private fun installImageLoader() = SingletonImageLoader.setSafe { context ->
        val http = OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).build()
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { http })) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.15).build() }
            .diskCache { DiskCache.Builder().directory(context.cacheDir.resolve("images").toOkioPath()).maxSizeBytes(120L * 1024 * 1024).build() }
            .decoderCoroutineContext(Dispatchers.IO.limitedParallelism(2))
            .allowRgb565(true)
            .build()
    }

    override fun onResume() {
        super.onResume()
        // Achats faits ailleurs, remboursements : on relit l'état Premium à chaque retour.
        vm.billing.refresh()
    }
}

@Composable
internal fun App(vm: AppViewModel) {
    val screen by vm.screen.collectAsStateWithLifecycle()
    val crash by vm.crashReport.collectAsStateWithLifecycle()
    crash?.let { report ->
        CrashScreen(report) { vm.crashReport.value = null }
        return
    }
    val toast by vm.toast.collectAsStateWithLifecycle()
    val pinRequest by vm.pinRequest.collectAsStateWithLifecycle()
    val reminder by vm.reminderAlert.collectAsStateWithLifecycle()
    val premiumPrompt by vm.premiumPrompt.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize()) {
        when (val s = screen) {
            Screen.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Chargement…")
            }
            is Screen.Login -> LoginScreen(vm, s.adding)
            Screen.Home -> HomeScreen(vm)
            is Screen.PlayLive -> LivePlayerScreen(vm, s.channelId)
            is Screen.PlayVod -> VodPlayerScreen(vm, s.item)
            is Screen.SeriesDetail -> SeriesDetailScreen(vm, s.series)
        }
        ToastHost(toast) { vm.toast.value = null }
    }
    if (pinRequest != null) {
        PinDialog("Code parental", onSubmit = vm::checkPin, onDismiss = { vm.pinRequest.value = null })
    }
    premiumPrompt?.let { feature -> PremiumDialog(vm, feature) { vm.premiumPrompt.value = null } }
    reminder?.let { r ->
        ActionSheet(
            title = r.title,
            subtitle = "Commence à ${hhmm(r.start)} sur ${r.channelName}",
            actions = listOf(
                SheetAction("Regarder maintenant", Icons.Play) { vm.watchReminder(r) },
                SheetAction("Plus tard", Icons.Close) { },
            ),
            onDismiss = { vm.reminderAlert.value = null },
        )
    }
}
