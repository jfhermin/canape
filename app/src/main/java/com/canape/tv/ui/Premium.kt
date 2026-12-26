package com.canape.tv.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.tv.material3.Icon
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.canape.tv.AppViewModel

/** Ce que débloque Premium (le reste de l'app est gratuit). */
val PREMIUM_FEATURES = listOf(
    "Onglet Sport : tous les matchs des 48 prochaines heures",
    "Rappels avant vos émissions",
    "Aperçu vidéo en survolant les chaînes",
    "Plusieurs playlists",
    "Catégorie « Pour vous »",
    "Télécommande et sauvegarde depuis le téléphone",
    "Minuterie de veille",
)

internal fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
    return null
}

@Composable
fun PremiumDialog(vm: AppViewModel, feature: String?, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) { PremiumCard(vm, feature, onDismiss) }
}

@Composable
fun PremiumCard(vm: AppViewModel, feature: String?, onDismiss: (() -> Unit)? = null, first: FocusRequester? = null) {
    val price by vm.billing.price.collectAsStateWithLifecycle()
    val activity = LocalContext.current.findActivity()
    val buy = first ?: remember { FocusRequester() }
    Column(
        Modifier.width(460.dp).clip(RoundedCornerShape(20.dp))
            .background(Panel).padding(26.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Premium, null, Modifier.size(26.dp), tint = Accent)
            Text("Canapé Premium", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(start = 10.dp))
        }
        if (feature != null) Text("$feature fait partie de Premium.", color = TextMain)
        Text("Un seul achat, à vie. Pas d'abonnement, pas de publicité.", color = Muted)
        Spacer(Modifier.height(6.dp))
        PREMIUM_FEATURES.forEach {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Check, null, Modifier.size(18.dp), tint = Accent)
                Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 10.dp))
            }
        }
        Spacer(Modifier.height(10.dp))
        TvButton("Débloquer Premium" + (price?.let { " · $it" } ?: ""), Modifier.fillMaxWidth().focusRequester(buy)) {
            if (activity != null) vm.buyPremium(activity)
        }
        TvButton("Restaurer mon achat", Modifier.fillMaxWidth()) { vm.billing.restore() }
        if (onDismiss != null) TvButton("Plus tard", Modifier.fillMaxWidth(), onClick = onDismiss)
    }
    LaunchedEffect(Unit) { if (onDismiss != null) runCatching { buy.requestFocus() } }
}
