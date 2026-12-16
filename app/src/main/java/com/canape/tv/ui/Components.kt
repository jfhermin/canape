package com.canape.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage

/** Élément de liste au style Canapé : orange plein au focus, orange doux si sélectionné. */
@Composable
fun CanapeListItem(
    selected: Boolean,
    onClick: () -> Unit,
    headline: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    supporting: (@Composable () -> Unit)? = null,
    leading: (@Composable BoxScope.() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    ListItem(
        selected = selected,
        onClick = onClick,
        onLongClick = onLongClick,
        headlineContent = headline,
        supportingContent = supporting,
        leadingContent = leading,
        trailingContent = trailing,
        modifier = modifier,
        shape = ListItemDefaults.shape(shape = RoundedCornerShape(10.dp)),
        colors = ListItemDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = TextMain,
            focusedContainerColor = Accent,
            focusedContentColor = OnAccent,
            selectedContainerColor = AccentSoft,
            selectedContentColor = TextMain,
            focusedSelectedContainerColor = Accent,
            focusedSelectedContentColor = OnAccent,
        ),
    )
}

/** Logo de chaîne dans un cartouche, avec les initiales si l'image manque. */
@Composable
fun ChannelLogo(url: String?, name: String, width: Dp, height: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(width, height).clip(RoundedCornerShape(8.dp)).background(PanelHigh),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1) }.uppercase(),
            color = Muted, fontWeight = FontWeight.Bold,
        )
        if (url != null) {
            AsyncImage(
                model = url, contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(4.dp),
            )
        }
    }
}

@Composable
fun ProgressLine(progress: Float, modifier: Modifier = Modifier, track: Color = Color(0x33FFFFFF)) {
    Box(modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(track)) {
        Box(Modifier.fillMaxWidth(progress).height(4.dp).background(Accent))
    }
}

@Composable
fun CenteredMessage(title: String, detail: String? = null, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        if (detail != null) {
            Text(detail, color = Muted, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(), color = Muted, style = MaterialTheme.typography.labelMedium,
        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier.padding(start = 12.dp, bottom = 8.dp),
    )
}
