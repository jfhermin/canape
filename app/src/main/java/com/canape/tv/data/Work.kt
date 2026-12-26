package com.canape.tv.data

import android.os.Process
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Fils réservés aux gros chargements (listes, guide). Leur priorité est plus basse que celle de
 * l'affichage et de la vidéo : sur une Fire TV, une actualisation ne doit jamais ralentir la télécommande.
 */
object Work {
    private val count = AtomicInteger()
    val dispatcher: CoroutineDispatcher = Executors.newFixedThreadPool(3) { job ->
        Thread({
            // Entre « normal » (0) et « arrière-plan » (10) : à partir de 10, Android réserve très peu de processeur.
            runCatching { Process.setThreadPriority(5) }
            job.run()
        }, "canape-fond-${count.incrementAndGet()}").apply { isDaemon = true }
    }.asCoroutineDispatcher()
}
