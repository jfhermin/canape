package com.canape.tv.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.canape.tv.AppViewModel
import com.canape.tv.R

@Composable
fun LoginScreen(vm: AppViewModel, adding: Boolean = false) {
    var server by rememberSaveable { mutableStateOf("") }
    var user by rememberSaveable { mutableStateOf("") }
    // Le mot de passe n'est pas « saveable » : il ne doit pas finir dans l'état sauvegardé du système.
    var pass by remember { mutableStateOf("") }
    val busy by vm.busy.collectAsStateWithLifecycle()
    val error by vm.loginError.collectAsStateWithLifecycle()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    val submit = { vm.login(server, user, pass) }
    val remote by vm.webRemoteInfo.collectAsStateWithLifecycle()
    androidx.activity.compose.BackHandler(enabled = adding) { vm.cancelLogin() }

    Row(Modifier.fillMaxSize()) {
        // Panneau de marque
        Column(
            Modifier.weight(1f).fillMaxHeight().padding(64.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Image(painterResource(R.drawable.ic_logo), contentDescription = null, modifier = Modifier.size(96.dp))
            Spacer(Modifier.height(24.dp))
            Text("Canapé", style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold)
            Text("Toute votre TV, sans version payante.", style = MaterialTheme.typography.titleLarge, color = Muted)
            Spacer(Modifier.height(32.dp))
            Tip("1", "Saisissez l'adresse du serveur donnée par votre fournisseur.")
            Tip("2", "Ou collez directement votre lien M3U complet : l'identifiant et le mot de passe seront lus dedans.")
            Tip("3", "Vos identifiants restent sur cette Fire TV, chiffrés.")
            remote?.let { Tip("📱", "Plus simple au téléphone : ouvrez $it") }
        }

        // Carte de connexion
        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
            Column(
                Modifier.width(420.dp).clip(RoundedCornerShape(20.dp)).background(Panel).padding(32.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(if (adding) "Ajouter une playlist" else "Connexion", style = MaterialTheme.typography.headlineSmall)
                TvField("Serveur ou lien M3U", server, { server = it }, KeyboardType.Uri,
                    Modifier.focusRequester(first))
                TvField("Identifiant", user, { user = it })
                TvField("Mot de passe", pass, { pass = it }, KeyboardType.Password,
                    password = true, onDone = submit)
                error?.let { Text(it, color = Danger) }
                Button(
                    onClick = submit,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.colors(
                        containerColor = PanelHigh, contentColor = TextMain,
                        focusedContainerColor = Accent, focusedContentColor = OnAccent,
                    ),
                ) {
                    Text(if (busy) "Connexion en cours…" else if (adding) "Ajouter" else "Se connecter",
                        modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
                if (adding) TvButton("Annuler", Modifier.fillMaxWidth()) { vm.cancelLogin() }
            }
        }
    }
}

@Composable
private fun Tip(n: String, text: String) {
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(28.dp).clip(RoundedCornerShape(14.dp)).background(AccentSoft), contentAlignment = Alignment.Center) {
            Text(n, color = Accent, fontWeight = FontWeight.Bold)
        }
        Text(text, color = Muted, modifier = Modifier.padding(start = 12.dp, top = 3.dp))
    }
}

@Composable
private fun TvField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    type: KeyboardType = KeyboardType.Text,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    onDone: (() -> Unit)? = null,
) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { androidx.compose.material3.Text(label) },
        singleLine = true,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = type,
            autoCorrectEnabled = false,
            imeAction = if (onDone != null) ImeAction.Done else ImeAction.Next,
        ),
        keyboardActions = KeyboardActions(
            onNext = { focus.moveFocus(FocusDirection.Down) },
            onDone = { onDone?.invoke() },
        ),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = TextMain,
            unfocusedTextColor = TextMain,
            cursorColor = Accent,
            focusedBorderColor = Accent,
            unfocusedBorderColor = PanelHigh,
            focusedLabelColor = Accent,
            unfocusedLabelColor = Muted,
            focusedContainerColor = Night,
            unfocusedContainerColor = Night,
        ),
        shape = RoundedCornerShape(12.dp),
        // Sur télécommande, haut/bas doivent quitter le champ au lieu d'y rester bloqués.
        modifier = modifier.fillMaxWidth().onPreviewKeyEvent {
            if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (it.key) {
                Key.DirectionDown -> focus.moveFocus(FocusDirection.Down)
                Key.DirectionUp -> focus.moveFocus(FocusDirection.Up)
                else -> false
            }
        },
    )
}
