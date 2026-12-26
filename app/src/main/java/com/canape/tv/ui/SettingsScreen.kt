package com.canape.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.canape.tv.AppViewModel
import com.canape.tv.BuildConfig
import com.canape.tv.data.LangOption
import com.canape.tv.data.Languages

private enum class Page(val label: String, val icon: ImageVector) {
    PLAYLISTS("Playlists", Icons.Playlist),
    DISPLAY("Lecture et affichage", Icons.Tv),
    LANGUAGES("Langues", Icons.Subtitles),
    PARENTAL("Contrôle parental", Icons.Lock),
    REMINDERS("Rappels", Icons.Bell),
    SLEEP("Minuterie de veille", Icons.Sleep),
    PHONE("Téléphone", Icons.Phone),
    CONTENT("Mise à jour", Icons.Refresh),
    PREMIUM("Canapé Premium", Icons.Premium),
    ABOUT("À propos", Icons.Info),
}

/** Réglages : les rubriques à gauche, une ligne par réglage à droite avec son état. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SettingsSection(vm: AppViewModel, modifier: Modifier) {
    val global by vm.global.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableStateOf(Page.PLAYLISTS) }
    var confirmDelete by remember { mutableStateOf(false) }
    // Création du code : saisie puis confirmation.
    var newPin by remember { mutableStateOf<String?>(null) }
    var pinStage by remember { mutableIntStateOf(0) } // 0 = rien, 1 = nouveau code, 2 = confirmation
    val current = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    TakeFocus(vm, current)

    Row(modifier, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        Column(Modifier.width(232.dp).fillMaxHeight()) {
            PageTitle("Réglages")
            Spacer(Modifier.height(10.dp))
            Column(
                Modifier.focusProperties { enter = { current } }.focusGroup(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Page.entries.forEach { p ->
                    CanapeListItem(
                        selected = p == page,
                        onClick = { page = p; focus.moveFocus(FocusDirection.Right) },
                        modifier = (if (p == page) Modifier.focusRequester(current) else Modifier)
                            .onFocusChanged { if (it.isFocused) page = p },
                        leading = { Icon(p.icon, null, Modifier.size(20.dp)) },
                        headline = { Text(p.label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        minHeight = 40.dp,
                    )
                }
            }
        }
        key(page) {
            SettingsPage(vm, page, Modifier.weight(1f).padding(top = 50.dp),
                onDelete = { confirmDelete = true }, onNewPin = { pinStage = 1 })
        }
    }

    if (confirmDelete) {
        val active by vm.activeProfile.collectAsStateWithLifecycle()
        ActionSheet(
            title = "Supprimer « ${active?.name.orEmpty()} » ?",
            subtitle = "Identifiants, favoris et reprises de cette playlist seront effacés de la Fire TV.",
            actions = listOf(
                SheetAction("Garder la playlist", Icons.Close) { },
                SheetAction("Supprimer", Icons.Delete) { vm.removeActiveProfile() },
            ),
            onDismiss = { confirmDelete = false },
        )
    }
    if (pinStage == 1) {
        PinDialog("Nouveau code", onSubmit = { newPin = it; pinStage = 2; true }, onDismiss = { pinStage = 0 })
    }
    if (pinStage == 2) {
        PinDialog("Confirmez le code", onSubmit = { pin ->
            if (pin == newPin) { vm.setPin(pin); vm.toast.value = if (global.pinHash == null) "Code parental enregistré" else "Code parental changé"; pinStage = 0; newPin = null }
            else { vm.toast.value = "Les deux codes sont différents"; pinStage = 1 }
            true
        }, onDismiss = { pinStage = 0; newPin = null })
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SettingsPage(vm: AppViewModel, page: Page, modifier: Modifier, onDelete: () -> Unit, onNewPin: () -> Unit) {
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val active by vm.activeProfile.collectAsStateWithLifecycle()
    val account by vm.account.collectAsStateWithLifecycle()
    val global by vm.global.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val remote by vm.webRemoteInfo.collectAsStateWithLifecycle()
    val sleepAt by vm.sleepAt.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val premium by vm.premium.collectAsStateWithLifecycle()
    val price by vm.billing.price.collectAsStateWithLifecycle()
    val activity = LocalContext.current.findActivity()
    fun requirePin(action: () -> Unit) {
        if (global.pinHash == null) action() else vm.pinRequest.value = action
    }

    // On entre toujours par la première ligne : pas de réglage sensible activé par un OK de trop.
    val entry = remember { FocusRequester() }
    val languages = if (page == Page.LANGUAGES) vm.languageOptions.collectAsStateWithLifecycle().value else null
    val entryIndex = when (page) {
        Page.PLAYLISTS, Page.PARENTAL, Page.SLEEP, Page.PHONE, Page.CONTENT -> 1
        Page.DISPLAY -> 0
        Page.LANGUAGES -> if (languages.isNullOrEmpty()) -1 else 1
        Page.REMINDERS -> if (prefs.reminders.isEmpty()) -1 else 1
        Page.PREMIUM, Page.ABOUT -> -1
    }
    val state = rememberLazyListState()
    val enterPage = Modifier.focusProperties {
        enter = { from ->
            if (from == FocusDirection.Right && state.layoutInfo.visibleItemsInfo.any { it.index == entryIndex }) entry else FocusRequester.Default
        }
    }.focusGroup()

    LazyColumn(modifier.then(enterPage), state = state, contentPadding = PaddingValues(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (page) {
            Page.PLAYLISTS -> {
                note("Chaque playlist garde ses favoris, ses catégories, ses rappels et ses reprises.")
                itemsIndexed(profiles, key = { _, it -> it.id }) { i, p ->
                    val on = p.id == active?.id
                    Setting(p.name, if (!on) "OK pour l'ouvrir" else account?.expiresAt?.let { "Ouverte, abonnement jusqu'au ${dayDate(it)}" } ?: "Ouverte",
                        Icons.Playlist, checked = on, entry = entry.takeIf { i == 0 }) { vm.switchProfile(p) }
                }
                item { Setting("Ajouter une playlist", null, Icons.Add, entry = entry.takeIf { profiles.isEmpty() }) { vm.startAddingPlaylist() } }
                if (active != null) item { Setting("Supprimer « ${active?.name.orEmpty()} »", "Une confirmation est demandée", Icons.Delete, onClick = onDelete) }
            }
            Page.DISPLAY -> {
                item {
                    Setting("Ouvrir sur la liste des chaînes", "Sinon, l'app s'ouvre sur l'accueil", toggle = global.startOnTv, entry = entry) {
                        vm.setStartOnTv(!global.startOnTv)
                    }
                }
                item {
                    Setting("Aperçu vidéo", "La chaîne survolée se lance en petit", toggle = global.previewOnHover) {
                        vm.setPreviewOnHover(!global.previewOnHover)
                    }
                }
                item {
                    Setting("Masquer les chaînes en panne", "Celles qui ont échoué dans les dernières 24 h", toggle = global.hideFailedChannels) {
                        vm.setHideFailed(!global.hideFailedChannels)
                    }
                }
                item {
                    Setting("Format du direct", "Essayez l'autre si les chaînes coupent souvent", value = if (prefs.liveFormat == "ts") "TS" else "HLS") {
                        vm.toggleLiveFormat()
                    }
                }
                if (prefs.hiddenCategories.isNotEmpty()) {
                    item { SectionTitle("Catégories masquées, OK pour réafficher", Modifier.padding(top = 12.dp)) }
                    items(prefs.hiddenCategories.toList(), key = { it }) { key ->
                        val (kind, id) = key.split(":", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                        Setting(vm.categoryName(key), null, Icons.Hide) { vm.toggleHidden(kind, id) }
                    }
                }
            }
            Page.LANGUAGES -> {
                val found = languages.orEmpty().filter { it.code != Languages.UNTAGGED }
                val untagged = languages.orEmpty().firstOrNull { it.code == Languages.UNTAGGED }
                note(when {
                    languages == null -> "Recherche des langues de votre playlist…"
                    found.isEmpty() -> "Aucune langue reconnue dans les noms de cette playlist."
                    prefs.languages.isEmpty() -> "Tout est affiché. Cochez une ou plusieurs langues pour ne voir qu'elles."
                    else -> "Seules les langues cochées sont affichées. Vos favoris et vos reprises restent toujours visibles."
                })
                // Un choix peut ne plus exister dans la playlist : il reste décochable.
                val gone = (prefs.languages - found.map { it.code }.toSet()).map { LangOption(it, Languages.label(it), 0, emptyList()) }
                if (languages != null) item(key = "toutes") {
                    Setting("Toutes les langues", null, toggle = prefs.languages.isEmpty(), entry = entry) { vm.clearLanguages() }
                }
                if (languages != null) items(found + gone, key = { it.code }) { l ->
                    Setting(l.label, (listOf(plural(l.count)) + l.examples).joinToString("  ·  "),
                        toggle = l.code in prefs.languages) { vm.toggleLanguage(l.code) }
                }
                if (untagged != null && found.isNotEmpty()) item(key = "non-classes") {
                    Setting("Montrer aussi les contenus non classés", (listOf(plural(untagged.count)) + untagged.examples).joinToString("  ·  "),
                        toggle = prefs.showUntagged) { vm.setShowUntagged(!prefs.showUntagged) }
                }
                if (found.any { it.code in setOf("EN", "UK", "US") }) item(key = "anglais") {
                    Setting("Séparer Royaume-Uni et États-Unis", "Sinon, EN, UK et US sont réunis sous « Anglais »",
                        toggle = prefs.splitEnglish) { vm.setSplitEnglish(!prefs.splitEnglish) }
                }
            }
            Page.PARENTAL -> {
                note(if (global.pinHash == null) "Créez un code pour pouvoir verrouiller des catégories."
                    else "Pour verrouiller une catégorie : appui long sur OK dans la liste des catégories.")
                item { Setting(if (global.pinHash == null) "Créer un code" else "Changer le code", "4 chiffres", Icons.Lock, entry = entry) { requirePin(onNewPin) } }
                if (global.pinHash != null) item { Setting("Supprimer le code", null, Icons.LockOpen) { requirePin { vm.setPin(null) } } }
                item {
                    Setting("Verrouiller les catégories adultes", "Repérées automatiquement par leur nom", toggle = global.lockAdult) {
                        if (global.lockAdult) requirePin { vm.setLockAdult(false) } else vm.setLockAdult(true)
                    }
                }
            }
            Page.REMINDERS -> {
                note(if (prefs.reminders.isEmpty()) "Aucun rappel. Dans le Guide ou le Sport, faites OK sur une émission à venir."
                    else "OK pour retirer un rappel.")
                itemsIndexed(prefs.reminders.sortedBy { it.start }, key = { _, it -> "${it.channelId}@${it.start}" }) { i, r ->
                    Setting(r.title, "${dayName(r.start)} ${hhmm(r.start)}, ${r.channelName}", Icons.BellOn, entry = entry.takeIf { i == 0 }) { vm.removeReminder(r) }
                }
            }
            Page.SLEEP -> {
                note(sleepAt?.let { "Arrêt de la lecture prévu à ${hhmm(it / 1000)}." } ?: "Arrête la lecture au bout du temps choisi.")
                items(listOf(30, 60, 90, 120)) { m -> Setting("$m minutes", null, Icons.Sleep, entry = entry.takeIf { m == 30 }) { vm.setSleepTimer(m) } }
                if (sleepAt != null) item { Setting("Désactiver la minuterie", null, Icons.Close) { vm.setSleepTimer(null) } }
            }
            Page.PHONE -> {
                note("Tapez vos recherches et ajoutez une playlist avec le clavier du téléphone, sauvegardez et restaurez vos réglages.")
                item {
                    Setting("Télécommande sur le téléphone", remote?.let { "Sur le même Wi-Fi, ouvrez $it" } ?: "Désactivée",
                        toggle = global.webRemote, entry = entry) { vm.setWebRemote(!global.webRemote) }
                }
            }
            Page.CONTENT -> {
                note("Les listes se mettent à jour à chaque lancement, le guide toutes les 12 heures.")
                item { Setting(if (loading) "Actualisation en cours…" else "Actualiser chaînes, films et séries", null, Icons.Refresh, entry = entry) { vm.refresh() } }
                item { Setting("Retélécharger le guide", null, Icons.Guide) { vm.refreshGuide() } }
            }
            Page.PREMIUM -> {
                val store = vm.billing.storeName
                note(when {
                    store == null -> "Version personnelle : tout est débloqué."
                    premium -> "Premium est actif sur ce compte $store. Merci !"
                    else -> "Un seul achat, à vie. Pas d'abonnement, pas de publicité."
                })
                items(PREMIUM_FEATURES) { f ->
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Check, null, Modifier.size(18.dp), tint = Accent)
                        Text(f, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 10.dp))
                    }
                }
                if (store != null && !premium) item {
                    Setting("Débloquer Premium", null, Icons.Premium, value = price) { activity?.let(vm::buyPremium) }
                }
                if (store != null) item { Setting("Restaurer mon achat", null, Icons.Refresh) { vm.billing.restore() } }
            }
            Page.ABOUT -> note(
                "Canapé ${BuildConfig.VERSION_NAME}, lecteur sans publicité ni compte.\n" +
                    "Vos identifiants restent chiffrés sur cette Fire TV.\n\n" +
                    "Composants libres : AndroidX Media3 (ExoPlayer), Jetpack Compose, OkHttp, Coil, " +
                    "kotlinx.serialization et Material Symbols (licence Apache 2.0), NanoHTTPD (licence BSD), " +
                    "police Figtree (licence OFL).",
            )
        }
    }
}

private fun plural(n: Int) = if (n > 1) "$n contenus" else "$n contenu"

private fun LazyListScope.note(text: String) = item {
    Text(text, color = Muted, style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp))
}

/** Une ligne de réglage : [toggle] montre un interrupteur, [value] la valeur en cours. */
@Composable
private fun Setting(
    title: String, detail: String?, icon: ImageVector? = null, value: String? = null,
    toggle: Boolean? = null, checked: Boolean = false,
    entry: FocusRequester? = null, onClick: () -> Unit,
) {
    CanapeListItem(
        selected = checked, onClick = onClick, minHeight = 50.dp,
        modifier = if (entry != null) Modifier.focusRequester(entry) else Modifier,
        headline = { Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supporting = detail?.let { { SubText(it) } },
        leading = icon?.let { { Icon(it, null, Modifier.size(22.dp)) } },
        trailing = when {
            toggle != null -> ({ Toggle(toggle) })
            value != null -> ({ Text(value, style = MaterialTheme.typography.titleSmall) })
            checked -> ({ Icon(Icons.Check, "Ouverte", Modifier.size(20.dp)) })
            else -> null
        },
    )
}

/** Interrupteur, avec le mot « Oui » ou « Non » : la couleur seule ne suffit pas. */
@Composable
private fun Toggle(on: Boolean) {
    val c = LocalContentColor.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SubText(if (on) "Oui" else "Non")
        Box(Modifier.size(38.dp, 22.dp).clip(CircleShape).background(if (on) Accent else c.copy(alpha = 0.25f)).padding(3.dp)) {
            Box(Modifier.align(if (on) Alignment.CenterEnd else Alignment.CenterStart).size(16.dp).clip(CircleShape)
                .background(if (on) OnFocus else c))
        }
    }
}
