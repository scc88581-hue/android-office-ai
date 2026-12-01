package com.tools123.epubreader.billing

import android.app.Activity
import com.android.billingclient.api.*
import com.tools123.epubreader.R
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

internal class PlayCheckout(private val access: DocumentAccess) : PurchasesUpdatedListener, BillingClientStateListener {
    enum class SubscriptionState { Loading, Available, Pending, Verifying, Retry, Active }
    val subscription = MutableStateFlow(SubscriptionState.Loading)
    private var receiptToken: String? = null
    private var queryGeneration = 0L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val billing = BillingClient.newBuilder(access.context).setListener(this)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection().build()
    private var connecting = false
    private val weeklyId = "powerreadr"
    private var weeklyDetails: ProductDetails? = null
    private var weeklyOffer: ProductDetails.SubscriptionOfferDetails? = null
    private var weeklyJob: Job? = null
    val weeklyPrice = MutableStateFlow<String?>(null)
    private var verifyJob: Job? = null
    private var closed = false
    val annualPrice = MutableStateFlow<String?>(null)
    private var annualOffer: ProductDetails.SubscriptionOfferDetails? = null
    val message = MutableStateFlow<Int?>(null)
    private val ok = BillingClient.BillingResponseCode.OK

    fun refresh() {
        if (closed || connecting) return
        if (billing.isReady) load() else {
            connecting = true
            billing.startConnection(this)
        }
    }
    override fun onBillingSetupFinished(result: BillingResult) {
        connecting = false
        if (closed) return
        if (result.responseCode == ok) load() else message.value = R.string.pro_unavailable
    }
    override fun onBillingServiceDisconnected() { connecting = false }
    private fun load() {
        if (com.tools123.epubreader.BuildConfig.MANAGED_AI.isNotEmpty()) loadWeekly()
        billing.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()) { result, items ->
            if (!closed && result.responseCode == ok) applyPurchases(items, authoritative = true)
        }
    }
    private fun loadWeekly() {
        val type = BillingClient.ProductType.SUBS
        val item = QueryProductDetailsParams.Product.newBuilder().setProductId(weeklyId).setProductType(type).build()
        billing.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(listOf(item)).build()) { _, result ->
            if (!closed) {
                weeklyDetails = result.productDetailsList.firstOrNull { it.productId == weeklyId }
                val basePlans = weeklyDetails?.subscriptionOfferDetails.orEmpty().filter { it.offerId == null }
                fun offer(period: String) = basePlans.firstOrNull {
                    it.pricingPhases.pricingPhaseList.singleOrNull()?.billingPeriod == period
                }
                weeklyOffer = offer("P1W")
                annualOffer = offer("P1Y")
                weeklyPrice.value = weeklyOffer?.pricingPhases?.pricingPhaseList?.singleOrNull()?.formattedPrice
                annualPrice.value = annualOffer?.pricingPhases?.pricingPhaseList?.singleOrNull()?.formattedPrice
            }
        }
        val generation = ++queryGeneration
        billing.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(type).build()) { result, items ->
            scope.launch {
                if (!closed && generation == queryGeneration && result.responseCode == ok) applyWeekly(items, true)
            }
        }
    }
    private fun applyWeekly(items: List<Purchase>, authoritative: Boolean) {
        val purchases = items.filter { weeklyId in it.products }
        val receipt = purchases.firstOrNull { it.purchaseState == Purchase.PurchaseState.PURCHASED }
        if (receipt == null && !authoritative && purchases.isEmpty()) return
        if (receipt == null) {
            weeklyJob?.cancel()
            receiptToken = null
            if (authoritative) access.clearWeekly()
            subscription.value = if (purchases.isEmpty()) SubscriptionState.Available else SubscriptionState.Pending
            if (purchases.isNotEmpty()) message.value = R.string.pro_pending
            return
        }
        if (receiptToken == receipt.purchaseToken && weeklyJob?.isActive == true) return
        verifySubscription(receipt.purchaseToken)
    }
    fun retryVerification() {
        val token = receiptToken
        if (token == null) refresh() else if (weeklyJob?.isActive != true) verifySubscription(token)
    }
    private fun verifySubscription(token: String) {
        weeklyJob?.cancel()
        receiptToken = token
        subscription.value = SubscriptionState.Verifying
        weeklyJob = scope.launch {
            try {
                subscription.value = if (access.verifyWeekly(token)) SubscriptionState.Active else SubscriptionState.Retry
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { subscription.value = SubscriptionState.Retry }
        }
    }
    override fun onPurchasesUpdated(result: BillingResult, purchases: List<Purchase>?) {
        if (closed) return
        when (result.responseCode) {
            ok -> {
                if (purchases.orEmpty().any { DocumentAccess.PRODUCT in it.products }) applyPurchases(purchases.orEmpty(), false)
                if (purchases.orEmpty().any { weeklyId in it.products }) {
                    ++queryGeneration
                    applyWeekly(purchases.orEmpty(), false)
                }
            }
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> refresh()
            BillingClient.BillingResponseCode.USER_CANCELED -> message.value = null
            else -> message.value = R.string.pro_unavailable
        }
    }
    private fun applyPurchases(items: List<Purchase>, authoritative: Boolean) {
        val matching = items.filter { DocumentAccess.PRODUCT in it.products }
        val purchase = matching.firstOrNull { it.purchaseState == Purchase.PurchaseState.PURCHASED }
        verifyJob?.cancel()
        if (purchase == null) {
            if (authoritative) access.setOwned(false)
            if (matching.any { it.purchaseState == Purchase.PurchaseState.PENDING }) message.value = R.string.pro_pending
            return
        }
        verifyJob = scope.launch {
            try {
                val verified = access.verify(purchase.purchaseToken)
                access.setOwned(verified)
                message.value = if (verified) R.string.pro_owned else R.string.pro_unavailable
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message.value = R.string.pro_network }
        }
    }
    fun buy(activity: Activity, weekly: Boolean) {
        if (subscription.value != SubscriptionState.Available) return
        val product = weeklyDetails ?: return refresh()
        val offer = (if (weekly) weeklyOffer else annualOffer) ?: return refresh()
        val item = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(product).setOfferToken(offer.offerToken).build()
        val params = BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(item)).build()
        if (billing.launchBillingFlow(activity, params).responseCode != ok) message.value = R.string.pro_unavailable
    }
    fun close() { closed = true; scope.cancel(); billing.endConnection() }
}
