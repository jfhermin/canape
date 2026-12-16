package com.canape.tv.premium

import android.app.Activity
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Identifiant du produit Premium (achat unique, à vie), le même sur Amazon et Google Play. */
const val PREMIUM_SKU = "canape_premium"

/**
 * Achat de Canapé Premium. Une implémentation par magasin (dossiers src/direct, src/amazon, src/play),
 * créée par createBilling().
 */
interface Billing {
    /** Premium débloqué (gardé en mémoire pour marcher sans réseau). */
    val premium: StateFlow<Boolean>
    /** Prix affiché par le magasin, dans la devise de l'utilisateur. */
    val price: StateFlow<String?>
    /** Nom du magasin, ou null pour la version personnelle (tout débloqué). */
    val storeName: String?
    /** À appeler au retour dans l'app : relit les achats (remboursement, achat sur un autre appareil). */
    fun refresh()
    fun buy(activity: Activity)
    fun restore()
}

/** Mémorise l'état Premium sur l'appareil. */
internal class PremiumCache(context: Context) {
    private val prefs = context.getSharedPreferences("premium", Context.MODE_PRIVATE)
    val state = MutableStateFlow(prefs.getBoolean("on", false))
    fun set(on: Boolean) {
        if (state.value == on) return
        state.value = on
        prefs.edit().putBoolean("on", on).apply()
    }
}
