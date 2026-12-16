package com.canape.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.canape.tv.AppViewModel
import com.canape.tv.BuildConfig

/** Réglages : playlists, code parental, affichage, télécommande, rappels, minuterie, à propos. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RowScope.SettingsSection(vm: AppViewModel) {
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val active by vm.activeProfile.collectAsStateWithLifecycle()
    val global by vm.global.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val remote by vm.webRemoteInfo.collectAsStateWithLifecycle()
    val sleepAt by vm.sleepAt.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val premium by vm.premium.collectAsStateWithLifecycle()
    val price by vm.billing.price.collectAsStateWithLifecycle()
    val activity = androidx.compose.ui.platform.LocalContext.current.findActivity()

    var confirmDelete by remember { mutableStateOf(false) }
    // Création du code : saisie puis confirmation.
    var newPin by remember { mutableStateOf<String?>(null) }
    var pinStage by remember { mutableStateOf(0) } // 0 = rien, 1 = nouveau code, 2 = confirmation
    fun requirePin(action: () -> Unit) {
        if (global.pinHash == null) action() else vm.pinRequest.value = action
    }

    LazyColumn(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            val store = vm.billing.storeName
            Group(
                "✦ Canapé Premium",
                when {
                    store == null -> "Version personnelle : tout est débloqué."
                    premium -> "Premium est actif sur ce compte $store. Merci !"
                    else -> "Achat unique à vie" + (price?.let { " ($it)" } ?: "") + " : " +
                        PREMIUM_FEATURES.joinToString(", ") { it.substringBefore(" :").lowercase() } + "."
                },
            ) {
                if (store != null && !premium) TvButton("Débloquer Premium" + (price?.let { " · $it" } ?: "")) {
                    activity?.let(vm::buyPremium)
                }
                if (store != null) TvButton("Restaurer mon achat") { vm.billing.restore() }
            }
        }
        item {
            Group("Playlists", "Chaque playlist garde ses favoris, catégories, rappels et reprises.") {
                profiles.forEach { p ->
                    TvButton((if (p.id == active?.id) "● " else "") + p.name, selected = p.id == active?.id) { vm.switchProfile(p) }
                }
                TvButton("＋ Ajouter une playlist") { vm.startAddingPlaylist() }
                TvButton("Supprimer « ${active?.name ?: ""} »") { confirmDelete = true }
            }
        }
        item {
            Group("Contrôle parental", if (global.pinHash == null) "Aucun code : créez-en un pour verrouiller des catégories."
                else "Appui long sur une catégorie pour la verrouiller ou la masquer.") {
                TvButton(if (global.pinHash == null) "Créer un code" else "Changer le code") {
                    requirePin { pinStage = 1 }
                }
                if (global.pinHash != null) TvButton("Supprimer le code") { requirePin { vm.setPin(null) } }
                TvButton("Catégories adultes verrouillées : ${yesNo(global.lockAdult)}", selected = global.lockAdult) {
                    if (global.lockAdult) requirePin { vm.setLockAdult(false) } else vm.setLockAdult(true)
                }
            }
        }
        item {
            Group("Lecture et affichage", null) {
                TvButton("Aperçu au survol : ${yesNo(global.previewOnHover)}", selected = global.previewOnHover) {
                    vm.setPreviewOnHover(!global.previewOnHover)
                }
                TvButton("Masquer les chaînes en panne : ${yesNo(global.hideFailedChannels)}", selected = global.hideFailedChannels) {
                    vm.setHideFailed(!global.hideFailedChannels)
                }
                TvButton("Format du direct : ${if (prefs.liveFormat == "ts") "TS" else "HLS"}") {
                    vm.toast.value = "Format du direct : " + if (vm.toggleLiveFormat() == "ts") "TS" else "HLS"
                }
            }
        }
        item {
            Group("Télécommande depuis le téléphone",
                remote?.let { "Sur le même Wi-Fi, ouvrez $it" }
                    ?: "Tapez vos recherches et ajoutez une playlist au clavier du téléphone. Sauvegarde et restauration des réglages.") {
                TvButton("Télécommande web : ${yesNo(global.webRemote)}", selected = global.webRemote) { vm.setWebRemote(!global.webRemote) }
            }
        }
        item {
            Group("Mise à jour des contenus", "Les listes se mettent à jour à chaque lancement, le guide toutes les 12 h.") {
                TvButton(if (loading) "Actualisation…" else "Actualiser chaînes, films et séries") { vm.refresh() }
                TvButton("Retélécharger le guide") { vm.refreshGuide() }
            }
        }
        item {
            Group("Minuterie de veille", sleepAt?.let { "Arrêt prévu à ${hhmm(it / 1000)}" } ?: "Arrête la lecture au bout du temps choisi.") {
                listOf(30, 60, 90, 120).forEach { m -> TvButton("$m min") { vm.setSleepTimer(m) } }
                if (sleepAt != null) TvButton("Désactiver") { vm.setSleepTimer(null) }
            }
        }
        if (prefs.reminders.isNotEmpty()) item {
            Group("Rappels", "OK pour retirer un rappel.") {
                prefs.reminders.sortedBy { it.start }.forEach { r ->
                    TvButton("🔔 ${dayName(r.start)} ${hhmm(r.start)} · ${r.title.take(28)}") { vm.removeReminder(r) }
                }
            }
        }
        if (prefs.hiddenCategories.isNotEmpty()) item {
            Group("Catégories masquées", "OK pour réafficher.") {
                prefs.hiddenCategories.forEach { key ->
                    val (kind, id) = key.split(":", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                    TvButton(vm.categoryName(key)) { vm.toggleHidden(kind, id) }
                }
            }
        }
        item {
            Group("À propos", null) {
                Text(
                    "Canapé ${BuildConfig.VERSION_NAME} · lecteur gratuit, sans publicité ni compte.\n" +
                        "Vos identifiants restent chiffrés sur cette Fire TV.\n" +
                        "Composants libres : AndroidX Media3 (ExoPlayer), Jetpack Compose, OkHttp, Coil, " +
                        "kotlinx.serialization (licence Apache 2.0) et NanoHTTPD (licence BSD).",
                    color = Muted, style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }

    if (confirmDelete) {
        ActionDialog(
            title = "Supprimer « ${active?.name ?: ""} » ?",
            subtitle = "Identifiants, favoris et reprises de cette playlist seront effacés de la Fire TV.",
            actions = listOf("Supprimer" to { vm.removeActiveProfile() }),
            onDismiss = { confirmDelete = false },
        )
    }
    if (pinStage == 1) {
        PinDialog("Nouveau code (4 chiffres)", onSubmit = { newPin = it; pinStage = 2; true }, onDismiss = { pinStage = 0 })
    }
    if (pinStage == 2) {
        PinDialog("Confirmez le code", onSubmit = { pin ->
            if (pin == newPin) { vm.setPin(pin); vm.toast.value = "Code parental enregistré"; pinStage = 0; newPin = null; true }
            else { vm.toast.value = "Les deux codes sont différents"; pinStage = 1; true }
        }, onDismiss = { pinStage = 0; newPin = null })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Group(title: String, detail: String?, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).padding(18.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = Accent)
        detail?.let { Text(it, color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp)) }
        FlowRow(
            Modifier.padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) { content() }
    }
}

private fun yesNo(b: Boolean) = if (b) "oui" else "non"
