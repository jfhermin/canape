package com.canape.tv.premium

import android.app.Activity
import android.app.Application
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Version personnelle (installée avec Downloader) : tout est débloqué, aucun achat. */
fun createBilling(app: Application, say: (String) -> Unit): Billing = object : Billing {
    override val premium: StateFlow<Boolean> = MutableStateFlow(true)
    override val price: StateFlow<String?> = MutableStateFlow(null)
    override val storeName: String? = null
    override fun refresh() = Unit
    override fun buy(activity: Activity) = Unit
    override fun restore() = Unit
}
