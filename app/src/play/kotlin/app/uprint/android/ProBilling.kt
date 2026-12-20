package app.uprint.android

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryProductDetailsResult
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** One purchasable Pro product with its Play-formatted price. */
data class ProOffer(val productId: String, val price: String, val subscription: Boolean, val offerToken: String?, val details: ProductDetails)

/**
 * Play-only Pro billing. Completely dormant while BuildConfig.PRO_ENABLED is false: no
 * BillingClient is created and no product query runs. Entitlements are cached in EntitlementStore.
 */
object ProBilling : PurchasesUpdatedListener {
    private const val TAG = "ProBilling"
    private var client: BillingClient? = null
    private var scope: CoroutineScope? = null
    private var entitlements: EntitlementStore? = null

    private val _offers = MutableStateFlow<List<ProOffer>>(emptyList())
    val offers: StateFlow<List<ProOffer>> = _offers

    fun start(activity: Activity) {
        if (!BuildConfig.PRO_ENABLED) return
        if (client != null) return
        entitlements = EntitlementStore(activity.applicationContext)
        val b = BillingClient.newBuilder(activity.applicationContext)
            .setListener(this)
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .build()
        client = b
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        b.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    queryOffers()
                    restore()
                } else Log.w(TAG, "billing setup failed: ${result.debugMessage}")
            }

            override fun onBillingServiceDisconnected() {
                Log.w(TAG, "billing disconnected")
            }
        })
    }

    fun stop() {
        scope?.cancel(); scope = null
        client?.endConnection(); client = null
        entitlements = null
    }

    private fun queryOffers() {
        val b = client ?: return
        val products = listOf(
            QueryProductDetailsParams.Product.newBuilder().setProductId(ProProducts.UNLOCK).setProductType(BillingClient.ProductType.INAPP).build(),
            QueryProductDetailsParams.Product.newBuilder().setProductId(ProProducts.MONTHLY).setProductType(BillingClient.ProductType.SUBS).build(),
            QueryProductDetailsParams.Product.newBuilder().setProductId(ProProducts.YEARLY).setProductType(BillingClient.ProductType.SUBS).build(),
        )
        b.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(products).build()) { result: BillingResult, qr: QueryProductDetailsResult ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                Log.w(TAG, "product query failed: ${result.debugMessage}")
                return@queryProductDetailsAsync
            }
            _offers.value = qr.productDetailsList.mapNotNull { d ->
                if (d.productType == BillingClient.ProductType.SUBS) {
                    val o = d.subscriptionOfferDetails?.firstOrNull() ?: return@mapNotNull null
                    ProOffer(d.productId, o.pricingPhases.pricingPhaseList.firstOrNull()?.formattedPrice ?: "", true, o.offerToken, d)
                } else {
                    ProOffer(d.productId, d.oneTimePurchaseOfferDetails?.formattedPrice ?: "", false, null, d)
                }
            }
        }
    }

    fun buy(activity: Activity, offer: ProOffer) {
        val b = client ?: return
        val p = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(offer.details)
        if (offer.subscription) offer.offerToken?.let { p.setOfferToken(it) }
        val r = b.launchBillingFlow(activity, BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(p.build())).build())
        if (r.responseCode != BillingClient.BillingResponseCode.OK) Log.w(TAG, "purchase launch failed: ${r.debugMessage}")
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: List<Purchase>?) {
        if (result.responseCode != BillingClient.BillingResponseCode.OK || purchases == null) {
            Log.w(TAG, "purchase update: ${result.debugMessage}")
            return
        }
        persist(purchases)
    }

    /** Re-applies entitlements after a reinstall or on a new device. */
    private fun restore() {
        val b = client ?: return
        listOf(BillingClient.ProductType.INAPP, BillingClient.ProductType.SUBS).forEach { type ->
            b.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(type).build()) { result, purchases ->
                if (result.responseCode == BillingClient.BillingResponseCode.OK) persist(purchases)
            }
        }
    }

    private fun persist(purchases: List<Purchase>) {
        val b = client ?: return
        val store = entitlements ?: return
        val s = scope ?: return
        purchases.forEach { p ->
            if (p.purchaseState != Purchase.PurchaseState.PURCHASED) return@forEach
            if (!p.isAcknowledged) b.acknowledgePurchase(
                AcknowledgePurchaseParams.newBuilder().setPurchaseToken(p.purchaseToken).build(),
            ) { r -> if (r.responseCode != BillingClient.BillingResponseCode.OK) Log.w(TAG, "acknowledge failed: ${r.debugMessage}") }
            s.launch {
                if (p.products.contains(ProProducts.UNLOCK)) store.setLifetimeUnlock(true)
                else store.setActiveSubscription(true)
            }
        }
    }
}

fun initProBilling(activity: Activity) = ProBilling.start(activity)

fun stopProBilling() = ProBilling.stop()

/** Renders nothing at all while Pro is disabled. */
@Composable
fun ProSection() {
    if (!BuildConfig.PRO_ENABLED) return
    val ctx = LocalContext.current
    val activity = ctx.hostActivity() ?: return
    val offers by ProBilling.offers.collectAsState()
    LaunchedEffect(Unit) { ProBilling.start(activity) }
    HorizontalDivider()
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.pro_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.pro_body), style = MaterialTheme.typography.bodySmall)
        offers.forEach { offer ->
            val label = when (offer.productId) {
                ProProducts.UNLOCK -> R.string.pro_offer_unlock
                ProProducts.MONTHLY -> R.string.pro_offer_monthly
                ProProducts.YEARLY -> R.string.pro_offer_yearly
                else -> null
            }
            OutlinedButton(onClick = { ProBilling.buy(activity, offer) }, modifier = Modifier.fillMaxWidth()) {
                Text((label?.let { stringResource(it) } ?: offer.productId) + " · " + offer.price)
            }
        }
    }
}

private fun Context.hostActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}
