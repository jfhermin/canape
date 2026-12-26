package com.canape.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import com.canape.tv.R
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Palette « salon de nuit » : fond ardoise froid et peu saturé, reposant dans le noir.
// Le focus est ivoire (contraste maximal, visible du canapé) ; l'orange de la marque
// ne sert qu'à dire « en cours » : progression, direct, élément actif.
val Night = Color(0xFF0B0F14)
val Panel = Color(0xFF141A21)
val PanelHigh = Color(0xFF202832)
val Focus = Color(0xFFF6F1E7)
val OnFocus = Color(0xFF14181D)
val Accent = Color(0xFFFF8A4C)
val TextMain = Color(0xFFF1EFEA)
val Muted = Color(0xFFA6AEB8)
val Danger = Color(0xFFFF7B74)
/** Fond des panneaux posés sur la vidéo : presque opaque, pour rester lisible sur toute image. */
val OverVideo = Color(0xF20B0F14)

// Marges de sécurité : rien d'important dans les 5 % du bord de l'écran.
val EdgeH = 48.dp
val EdgeV = 27.dp

private val Figtree = FontFamily(
    Font(R.font.figtree_regular, FontWeight.Normal),
    Font(R.font.figtree_medium, FontWeight.Medium),
    Font(R.font.figtree_semibold, FontWeight.SemiBold),
    Font(R.font.figtree_bold, FontWeight.Bold),
)

private fun style(size: TextUnit, line: TextUnit, weight: FontWeight) =
    TextStyle(fontFamily = Figtree, fontSize = size, lineHeight = line, fontWeight = weight)

// Rien sous 14 sp : c'est la taille minimale lisible à trois mètres selon Amazon.
private val CanapeType = Typography(
    displayLarge = style(48.sp, 54.sp, FontWeight.Bold),
    displayMedium = style(40.sp, 46.sp, FontWeight.Bold),
    displaySmall = style(32.sp, 37.sp, FontWeight.Bold),
    headlineLarge = style(30.sp, 35.sp, FontWeight.Bold),
    headlineMedium = style(26.sp, 31.sp, FontWeight.SemiBold),
    headlineSmall = style(23.sp, 28.sp, FontWeight.SemiBold),
    titleLarge = style(20.sp, 25.sp, FontWeight.SemiBold),
    titleMedium = style(17.sp, 22.sp, FontWeight.SemiBold),
    titleSmall = style(15.sp, 20.sp, FontWeight.SemiBold),
    bodyLarge = style(16.sp, 22.sp, FontWeight.Normal),
    bodyMedium = style(15.sp, 21.sp, FontWeight.Normal),
    bodySmall = style(14.sp, 20.sp, FontWeight.Normal),
    labelLarge = style(15.sp, 19.sp, FontWeight.Medium),
    labelMedium = style(14.sp, 18.sp, FontWeight.Medium),
    labelSmall = style(14.sp, 18.sp, FontWeight.Normal),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            onPrimary = OnFocus,
            background = Night,
            onBackground = TextMain,
            surface = Panel,
            onSurface = TextMain,
            surfaceVariant = PanelHigh,
            onSurfaceVariant = Muted,
        ),
        typography = CanapeType,
    ) {
        // Les champs de saisie viennent de Material 3 : même police que le reste.
        val field = androidx.compose.material3.Typography()
        androidx.compose.material3.MaterialTheme(
            typography = field.copy(bodyLarge = CanapeType.bodyLarge, bodySmall = CanapeType.bodySmall),
        ) {
        // Sans cela, le texte TV serait noir par défaut hors d'un Surface.
        CompositionLocalProvider(LocalContentColor provides TextMain) {
            Box(Modifier.fillMaxSize().background(Night)) { content() }
        }
        }
    }
}

private val timeFormat = SimpleDateFormat("HH:mm", Locale.FRANCE)
private val dateFormat = SimpleDateFormat("d MMM yyyy", Locale.FRANCE)
fun hhmm(sec: Long): String = timeFormat.format(Date(sec * 1000))
fun dayDate(sec: Long): String = dateFormat.format(Date(sec * 1000))

/** Heure actuelle en secondes, rafraîchie toutes les 15 s : progressions et heure affichée avancent seules. */
@Composable
fun rememberNow(): Long {
    val now by produceState(System.currentTimeMillis() / 1000) {
        while (true) { delay(15_000); value = System.currentTimeMillis() / 1000 }
    }
    return now
}

@Composable
fun rememberClock(): String = hhmm(rememberNow())

/** « Aujourd'hui », « Demain », sinon le jour de la semaine. */
internal fun dayName(sec: Long): String {
    val cal = java.util.Calendar.getInstance()
    fun midnight() = cal.apply {
        set(java.util.Calendar.HOUR_OF_DAY, 12); set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
    val today = midnight()
    cal.timeInMillis = sec * 1000
    // Arrondi : un changement d'heure ne décale pas le jour.
    return when (Math.round((midnight() - today) / 86_400_000.0).toInt()) {
        -1 -> "Hier"; 0 -> "Aujourd'hui"; 1 -> "Demain"
        else -> SimpleDateFormat("EEEE d", Locale.FRANCE).format(Date(sec * 1000)).replaceFirstChar { it.uppercase() }
    }
}
