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
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Text
import com.canape.tv.ui.AppTheme
import com.canape.tv.ui.CrashScreen
import com.canape.tv.ui.HomeScreen
import com.canape.tv.ui.LivePlayerScreen
import com.canape.tv.ui.LoginScreen
import com.canape.tv.ui.SeriesDetailScreen
import com.canape.tv.ui.VodPlayerScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashReporter.install(this)
        setContent { AppTheme { App() } }
    }
}

@Composable
private fun App(vm: AppViewModel = viewModel()) {
    val screen by vm.screen.collectAsStateWithLifecycle()
    val crash by vm.crashReport.collectAsStateWithLifecycle()
    crash?.let { report ->
        CrashScreen(report) { vm.crashReport.value = null }
        return
    }
    when (val s = screen) {
        Screen.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Chargement…")
        }
        Screen.Login -> LoginScreen(vm)
        Screen.Home -> HomeScreen(vm)
        is Screen.PlayLive -> LivePlayerScreen(vm, s.channelId)
        is Screen.PlayVod -> VodPlayerScreen(vm, s.item)
        is Screen.SeriesDetail -> SeriesDetailScreen(vm, s.series)
    }
}
