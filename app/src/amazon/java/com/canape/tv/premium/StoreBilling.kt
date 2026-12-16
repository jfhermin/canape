package com.canape.tv.premium

import android.app.Activity
import android.app.Application
import com.amazon.device.iap.PurchasingListener
import com.amazon.device.iap.PurchasingService
import com.amazon.device.iap.model.FulfillmentResult
import com.amazon.device.iap.model.ProductDataResponse
import com.amazon.device.iap.model.PurchaseResponse
import com.amazon.device.iap.model.PurchaseUpdatesResponse
import com.amazon.device.iap.model.UserDataResponse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

fun createBilling(app: Application, say: (String) -> Unit): Billing = AmazonBilling(app, say)

/** Achat intégré Amazon Appstore (produit « entitlement » = achat unique à vie). */
private class AmazonBilling(private val app: Application, private val say: (String) -> Unit) : Billing, PurchasingListener {
    private val cache = PremiumCache(app)
    override val premium: StateFlow<Boolean> = cache.state
    private val _price = MutableStateFlow<String?>(null)
    override val price: StateFlow<String?> = _price
    override val storeName = "Amazon Appstore"

    /** La clé publique fournie par la console Amazon doit être dans assets/, sinon le SDK refuse de travailler. */
    private val available = runCatching { app.assets.open("AppstoreAuthenticationKey.pem").close(); true }.getOrDefault(false)
    private var fullRestore = false
    private var foundInRestore = false

    init {
        if (available) runCatching { PurchasingService.registerListener(app, this) }
    }

    override fun refresh() {
        if (!available) return
        runCatching {
            PurchasingService.getUserData()
            PurchasingService.getPurchaseUpdates(false)
            PurchasingService.getProductData(setOf(PREMIUM_SKU))
        }
    }

    override fun buy(activity: Activity) {
        if (!available) { say("Achat indisponible : installez Canapé depuis l'Amazon Appstore"); return }
        runCatching { PurchasingService.purchase(PREMIUM_SKU) }.onFailure { say("Achat impossible pour le moment") }
    }

    override fun restore() {
        if (!available) { say("Achat indisponible sur cette version"); return }
        fullRestore = true
        foundInRestore = false
        runCatching { PurchasingService.getPurchaseUpdates(true) }
    }

    override fun onUserDataResponse(response: UserDataResponse) = Unit

    override fun onProductDataResponse(response: ProductDataResponse) {
        if (response.requestStatus == ProductDataResponse.RequestStatus.SUCCESSFUL) {
            response.productData[PREMIUM_SKU]?.price?.let { _price.value = it }
        }
    }

    override fun onPurchaseUpdatesResponse(response: PurchaseUpdatesResponse) {
        if (response.requestStatus != PurchaseUpdatesResponse.RequestStatus.SUCCESSFUL) {
            if (fullRestore) { fullRestore = false; say("Impossible de vérifier vos achats pour le moment") }
            return
        }
        for (r in response.receipts) {
            if (r.sku != PREMIUM_SKU) continue
            if (r.isCanceled) cache.set(false) else { cache.set(true); foundInRestore = true }
        }
        if (response.hasMore()) {
            PurchasingService.getPurchaseUpdates(false)
        } else if (fullRestore) {
            fullRestore = false
            if (!foundInRestore) cache.set(false)
            say(if (foundInRestore) "Premium restauré" else "Aucun achat Premium trouvé sur ce compte Amazon")
        }
    }

    override fun onPurchaseResponse(response: PurchaseResponse) {
        when (response.requestStatus) {
            PurchaseResponse.RequestStatus.SUCCESSFUL -> {
                val receipt = response.receipt
                if (receipt != null && receipt.sku == PREMIUM_SKU && !receipt.isCanceled) {
                    cache.set(true)
                    PurchasingService.notifyFulfillment(receipt.receiptId, FulfillmentResult.FULFILLED)
                    say("Merci ! Canapé Premium est débloqué ✦")
                }
            }
            PurchaseResponse.RequestStatus.ALREADY_PURCHASED -> restore()
            PurchaseResponse.RequestStatus.INVALID_SKU -> say("Produit Premium introuvable sur l'Appstore")
            else -> say("Achat annulé")
        }
    }
}
