package com.canape.tv

import android.content.Context
import java.io.File

/**
 * Enregistre l'erreur qui a fermé l'app, pour l'afficher au lancement suivant
 * (impossible sinon de savoir ce qui s'est passé sur la Fire TV).
 */
object CrashReporter {
    private fun file(ctx: Context) = File(ctx.filesDir, "last_crash.txt")

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val trace = error.stackTraceToString().lineSequence().take(40).joinToString("\n")
                file(app).writeText("Canapé ${BuildConfig.VERSION_NAME}\n$trace")
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Lit et efface le dernier rapport, en masquant les identifiants s'ils y figurent. */
    fun takeReport(ctx: Context, secrets: List<String>): String? {
        val f = file(ctx)
        if (!f.exists()) return null
        var text = runCatching { f.readText() }.getOrNull()
        f.delete()
        secrets.filter { it.length >= 3 }.forEach { s -> text = text?.replace(s, "***") }
        return text
    }
}
