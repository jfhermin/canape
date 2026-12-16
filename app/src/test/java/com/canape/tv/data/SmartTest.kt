package com.canape.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartTest {
    @Test fun `sport - mots cles et affiches`() {
        assertTrue(Smart.isSport("Ligue 1 : PSG - OM"))
        assertTrue(Smart.isSport("Rugby. Top 14 : Toulouse / Racing"))
        assertTrue(Smart.isSport("Formule 1 : Grand Prix d'Abou Dhabi"))
        assertTrue(Smart.isSport("Lyon - Lens", "beIN SPORTS 1"))
        assertFalse(Smart.isSport("Lyon - Lens", "TF1")) // un tiret seul ne suffit pas hors chaîne de sport
        assertFalse(Smart.isSport("Le journal de 20h", "TF1"))
        assertFalse(Smart.isSport("Matchmaking : l'amour en ligne")) // « match » doit être un mot entier
    }

    @Test fun `categories adultes detectees`() {
        assertTrue(Smart.isAdultCategory("FR| ADULTES XXX"))
        assertTrue(Smart.isAdultCategory("Adult +18"))
        assertFalse(Smart.isAdultCategory("FR| CINÉ ACTEUR"))
    }

    @Test fun `pour vous - heure proche ponderee`() {
        val stats = mapOf(
            Smart.statKey(1, 20) to 5,  // chaîne 1 : souvent à 20 h
            Smart.statKey(2, 8) to 9,   // chaîne 2 : le matin
            Smart.statKey(3, 21) to 4,  // chaîne 3 : à 21 h
            Smart.statKey(4, 23) to 1,
        )
        assertEquals(listOf(1, 3), Smart.forYou(stats, 20)) // la chaîne du matin n est pas proposée le soir
        assertEquals(2, Smart.forYou(stats, 8).first())
        assertEquals(listOf(1), Smart.forYou(mapOf(Smart.statKey(1, 23) to 3), 0)) // minuit : 23 h est proche
    }
}
