package com.canape.tv.premium

import android.app.Activity
import android.app.Application
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

fun createBilling(app: Application, say: (String) -> Unit): Billing = PlayBilling(app, say)

/** Google Play Billing : produit « canape_premium » à achat unique (non consommable). */
private class PlayBilling(app: Application, private val say: (String) -> Unit) : Billing {
    private val cache = PremiumCache(app)
    override val premium: StateFlow<Boolean> = cache.state
    private val _price = MutableStateFlow<String?>(null)
    override val price: StateFlow<String?> = _price
    override val storeName = "Google Play"
    private var details: ProductDetails? = null
    private var announce = false

    private val client: BillingClient = BillingClient.newBuilder(app)
        .setListener { result, purchases ->
            when (result.responseCode) {
                BillingClient.BillingResponseCode.OK -> { announce = true; purchases?.let { handle(it, full = false) } }
                BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> restore()
                BillingClient.BillingResponseCode.USER_CANCELED -> say("Achat annulé")
                else -> say("Achat impossible pour le moment")
            }
        }
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .build()

    private fun connected(block: () -> Unit) {
        if (client.isReady) { block(); return }
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) block()
            }
            override fun onBillingServiceDisconnected() = Unit
        })
    }

    override fun refresh() = connected {
        queryPurchases(announceResult = false)
        val params = QueryProductDetailsParams.newBuilder().setProductList(listOf(
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(PREMIUM_SKU).setProductType(BillingClient.ProductType.INAPP).build(),
        )).build()
        client.queryProductDetailsAsync(params) { result, list ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                details = list.firstOrNull { it.productId == PREMIUM_SKU }
                _price.value = details?.oneTimePurchaseOfferDetails?.formattedPrice
            }
        }
    }

    private fun queryPurchases(announceResult: Boolean) {
        client.queryPurchasesAsync(
            QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build(),
        ) { result, purchases ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                if (announceResult) say("Impossible de vérifier vos achats pour le moment")
                return@queryPurchasesAsync
            }
            handle(purchases, full = true)
            if (announceResult) say(if (premium.value) "Premium restauré" else "Aucun achat Premium trouvé sur ce compte Google")
        }
    }

    /** [full] = liste complète des achats : l'absence du produit veut dire « non acheté » (ou remboursé). */
    private fun handle(purchases: List<Purchase>, full: Boolean) {
        val mine = purchases.filter { PREMIUM_SKU in it.products }
        val owned = mine.firstOrNull { it.purchaseState == Purchase.PurchaseState.PURCHASED }
        if (owned != null) {
            cache.set(true)
            if (!owned.isAcknowledged) {
                client.acknowledgePurchase(
                    AcknowledgePurchaseParams.newBuilder().setPurchaseToken(owned.purchaseToken).build(),
                ) { }
            }
            if (announce) { announce = false; say("Merci ! Canapé Premium est débloqué ✦") }
        } else if (mine.any { it.purchaseState == Purchase.PurchaseState.PENDING }) {
            say("Paiement en attente : Premium sera débloqué dès sa validation")
        } else if (full) {
            cache.set(false)
        }
    }

    override fun buy(activity: Activity) = connected {
        val d = details
        if (d == null) { say("Produit Premium indisponible pour le moment"); refresh(); return@connected }
        val params = BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(
            BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(d).build(),
        )).build()
        client.launchBillingFlow(activity, params)
    }

    override fun restore() = connected { queryPurchases(announceResult = true) }
}
