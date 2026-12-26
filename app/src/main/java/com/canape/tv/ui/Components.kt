package com.canape.tv.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.canape.tv.AppViewModel

// ---------------------------------------------------------------- Focus

/**
 * Surface cliquable de base : tout ce qui reçoit le focus devient ivoire à texte sombre.
 * Une seule règle dans toute l'app, pour savoir où l'on est d'un coup d'œil.
 */
@Composable
fun FocusSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    radius: Dp = 10.dp,
    container: Color = Color.Transparent,
    content: Color = TextMain,
    focusedScale: Float = 1f,
    body: @Composable BoxScope.() -> Unit,
) {
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        enabled = enabled,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(radius)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = focusedScale),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            contentColor = content,
            focusedContainerColor = Focus,
            focusedContentColor = OnFocus,
            pressedContainerColor = Accent,
            pressedContentColor = OnFocus,
            disabledContainerColor = container,
            disabledContentColor = Muted,
        ),
        content = body,
    )
}

/** Carte à image : l'image garde ses couleurs, le focus est un cadre ivoire et un léger zoom. */
@Composable
fun FocusCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    radius: Dp = 12.dp,
    container: Color = Panel,
    body: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(radius)
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(3.dp, Focus), shape = shape),
            pressedBorder = Border(BorderStroke(3.dp, Accent), shape = shape),
        ),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container, contentColor = TextMain,
            focusedContainerColor = PanelHigh, focusedContentColor = TextMain,
            pressedContainerColor = PanelHigh, pressedContentColor = TextMain,
        ),
        content = body,
    )
}

/**
 * Pose le focus dans l'écran dès que son contenu est prêt, si quelqu'un l'a demandé
 * (démarrage, choix dans le menu, retour du lecteur).
 */
@Composable
fun TakeFocus(vm: AppViewModel, requester: FocusRequester, ready: Boolean = true) {
    val wanted by vm.restoreFocus.collectAsStateWithLifecycle()
    LaunchedEffect(wanted, ready) {
        if (!wanted || !ready) return@LaunchedEffect
        repeat(8) {
            withFrameNanos { }
            if (runCatching { requester.requestFocus() }.isSuccess) {
                vm.restoreFocus.value = false
                return@LaunchedEffect
            }
        }
        vm.restoreFocus.value = false
    }
}

/** Mémoire de position d'une longue liste, avec saut de page (⏪ / ⏩ ou CH+ / CH−). */
class FocusJump(start: Int) {
    val requester = FocusRequester()
    /** Dernier élément survolé : le focus y revient quand on rentre dans la liste. */
    var current by mutableIntStateOf(start)
    var target by mutableIntStateOf(-1)
}

fun Modifier.jumpTarget(jump: FocusJump, index: Int): Modifier =
    if (index == (if (jump.target >= 0) jump.target else jump.current)) focusRequester(jump.requester) else this

/** Va à [FocusJump.target] : [scroll] amène l'élément à l'écran, puis il prend le focus. */
@Composable
fun JumpEffect(jump: FocusJump, scroll: suspend (Int) -> Unit) {
    LaunchedEffect(jump.target) {
        val t = jump.target
        if (t < 0) return@LaunchedEffect
        scroll(t)
        withFrameNanos { }
        runCatching { jump.requester.requestFocus() }
        jump.current = t
        jump.target = -1
    }
}

/** ⏪ / ⏩ et CH+ / CH− font défiler d'une page : une longue liste se parcourt en quelques appuis. */
fun Modifier.pageKeys(onPage: (Int) -> Unit): Modifier = onPreviewKeyEvent {
    val dir = when (it.key) {
        Key.MediaRewind, Key.ChannelUp, Key.PageUp -> -1
        Key.MediaFastForward, Key.ChannelDown, Key.PageDown -> 1
        else -> return@onPreviewKeyEvent false
    }
    if (it.type == KeyEventType.KeyDown) onPage(dir)
    true
}

// ---------------------------------------------------------------- Listes et boutons

/** Ligne de liste : ivoire au focus, repère orange à gauche quand elle est sélectionnée. */
@Composable
fun CanapeListItem(
    selected: Boolean,
    onClick: () -> Unit,
    headline: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    supporting: (@Composable () -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    minHeight: Dp = 42.dp,
) {
    FocusSurface(
        onClick = onClick, onLongClick = onLongClick,
        container = if (selected) PanelHigh else Color.Transparent,
        modifier = modifier.fillMaxWidth(),
    ) {
        if (selected) SelectedMark()
        Row(
            Modifier.fillMaxWidth().heightIn(min = minHeight).padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) { leading(); Spacer(Modifier.width(12.dp)) }
            Column(Modifier.weight(1f)) { headline(); supporting?.invoke() }
            if (trailing != null) { Spacer(Modifier.width(12.dp)); trailing() }
        }
    }
}

@Composable
private fun BoxScope.SelectedMark() {
    Box(Modifier.align(Alignment.CenterStart).padding(start = 3.dp).width(3.dp).height(18.dp)
        .clip(RoundedCornerShape(2.dp)).background(Accent))
}

@Composable
fun TvButton(
    text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, selected: Boolean = false,
    enabled: Boolean = true, onClick: () -> Unit,
) {
    FocusSurface(
        onClick = onClick, modifier = modifier, enabled = enabled, radius = 20.dp, focusedScale = 1.03f,
        container = PanelHigh, content = if (selected) Accent else TextMain,
    ) {
        Row(Modifier.align(Alignment.Center).heightIn(min = 38.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
            Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ---------------------------------------------------------------- Éléments visuels

/** Logo de chaîne dans un cartouche, avec les initiales si l'image manque. */
@Composable
fun ChannelLogo(url: String?, name: String, width: Dp, height: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(width, height).clip(RoundedCornerShape(8.dp)).background(PanelHigh),
        contentAlignment = Alignment.Center,
    ) {
        LogoImage(url, name, Modifier.padding(4.dp))
    }
}

/** Logo sans cartouche : les initiales restent dessous tant que l'image n'est pas là. */
@Composable
fun BoxScope.LogoImage(url: String?, name: String, modifier: Modifier = Modifier) {
    var loaded by remember(url) { androidx.compose.runtime.mutableStateOf(false) }
    if (!loaded) Text(
        name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1) }.uppercase(),
        color = Muted, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.Center),
    )
    if (url != null) AsyncImage(
        model = url, contentDescription = null, contentScale = ContentScale.Fit,
        onSuccess = { loaded = true },
        modifier = Modifier.fillMaxSize().then(modifier),
    )
}

/** Barre de progression. Sur une ligne survolée, elle reprend la couleur du texte pour rester visible. */
@Composable
fun ProgressLine(progress: Float, modifier: Modifier = Modifier, height: Dp = 4.dp) {
    val track = LocalContentColor.current.copy(alpha = 0.22f)
    val onFocus = LocalContentColor.current == OnFocus
    Box(modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(2.dp)).background(track)) {
        Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(if (onFocus) Color(0xFFC2410C) else Accent))
    }
}

/** Texte secondaire qui reste lisible sur fond sombre comme sur fond ivoire. */
@Composable
fun SubText(text: String, modifier: Modifier = Modifier, maxLines: Int = 1) {
    val c = LocalContentColor.current
    Text(text, color = if (c == OnFocus) OnFocus.copy(alpha = 0.75f) else Muted, maxLines = maxLines,
        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, modifier = modifier)
}

@Composable
fun CenteredMessage(title: String, detail: String? = null, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        if (detail != null) {
            Text(detail, color = Muted, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

/** Titre d'écran, toujours au même endroit, avec d'éventuels boutons à droite. */
@Composable
fun PageTitle(text: String, modifier: Modifier = Modifier, detail: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(text, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, color = Muted, maxLines = 1, style = MaterialTheme.typography.bodyMedium)
        }
        actions()
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = Muted, maxLines = 1,
        overflow = TextOverflow.Ellipsis, modifier = modifier.padding(start = 12.dp, bottom = 8.dp))
}

/** Rappel d'une touche de la télécommande et de son effet. */
@Composable
fun KeyHint(key: String, effect: String) = KeyHint(effect) { Text(key, style = MaterialTheme.typography.labelMedium) }

@Composable
fun KeyHint(vararg keys: ImageVector, effect: String) = KeyHint(effect) { keys.forEach { Icon(it, null, Modifier.size(18.dp)) } }

@Composable
private fun KeyHint(effect: String, key: @Composable RowScope.() -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.clip(RoundedCornerShape(5.dp)).background(PanelHigh).padding(horizontal = 7.dp, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically, content = key)
        Text(effect, color = Muted, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
    }
}
