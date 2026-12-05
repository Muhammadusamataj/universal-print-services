package app.uprint.android

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.android.billingclient.api.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Play build: the app is free with no ads. "Support" lets users leave an optional tip through Google Play Billing.
 * Tips are consumable in-app products (so they can tip again); they unlock nothing. Google Play handles payment;
 * the app never sees payment details.
 */
object Support {
    private const val TAG = "Support"
    private const val PREFS = "support"
    /** Create these in Play Console → Monetize → In-app products (one-time, consumable), e.g. Rs 100 / 300 / 1000. */
    val PRODUCTS = listOf("support_small", "support_medium", "support_large")

    data class Tip(val id: String, val price: String, val details: ProductDetails)

    private val _tips = MutableStateFlow<List<Tip>>(emptyList())
    val tips: StateFlow<List<Tip>> = _tips
    private val _supporter = MutableStateFlow(false)
    /** True once this user has tipped at least once (kept on the phone only). */
    val supporter: StateFlow<Boolean> = _supporter
    private val _thanks = MutableStateFlow(false)
    /** True right after a successful tip, to show a thank-you message. */
    val thanks: StateFlow<Boolean> = _thanks

    private var billing: BillingClient? = null

    fun init(activity: Activity) {
        val app = activity.applicationContext
        _supporter.value = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("count", 0) > 0
        if (billing != null) return
        val client = BillingClient.newBuilder(app)
            .setListener { result, purchases ->
                if (result.responseCode == BillingClient.BillingResponseCode.OK) handle(app, purchases.orEmpty(), fresh = true)
            }
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .enableAutoServiceReconnection()
            .build()
        billing = client
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode != BillingClient.BillingResponseCode.OK) { Log.i(TAG, "billing unavailable: ${result.debugMessage}"); return }
                loadProducts()
                // A tip paid while the app was closed (or a pending payment that completed) is finished here.
                client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()) { r, list ->
                    if (r.responseCode == BillingClient.BillingResponseCode.OK) handle(app, list, fresh = false)
                }
            }
            override fun onBillingServiceDisconnected() {}
        })
    }

    private fun loadProducts() {
        val params = QueryProductDetailsParams.newBuilder().setProductList(PRODUCTS.map {
            QueryProductDetailsParams.Product.newBuilder().setProductId(it).setProductType(BillingClient.ProductType.INAPP).build()
        }).build()
        billing?.queryProductDetailsAsync(params) { result, res ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK) return@queryProductDetailsAsync
            _tips.value = res.productDetailsList.mapNotNull { d ->
                d.oneTimePurchaseOfferDetails?.let { Tip(d.productId, it.formattedPrice, d) }
            }.sortedBy { it.details.oneTimePurchaseOfferDetails?.priceAmountMicros ?: 0 }
        }
    }

    private fun handle(app: Context, purchases: List<Purchase>, fresh: Boolean) {
        purchases.filter { p -> p.products.any { it in PRODUCTS } && p.purchaseState == Purchase.PurchaseState.PURCHASED }.forEach { p ->
            // Consuming finishes the tip (and lets the user tip again). Unconsumed purchases are refunded by Google after 3 days.
            billing?.consumeAsync(ConsumeParams.newBuilder().setPurchaseToken(p.purchaseToken).build()) { r, _ ->
                if (r.responseCode == BillingClient.BillingResponseCode.OK) {
                    val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    prefs.edit().putInt("count", prefs.getInt("count", 0) + 1).apply()
                    _supporter.value = true
                    if (fresh) _thanks.value = true
                } else Log.w(TAG, "consume failed: ${r.responseCode} ${r.debugMessage}")
            }
        }
    }

    /** Opens Google Play's payment sheet for one tip. False if Play Billing is not ready. */
    fun tip(activity: Activity, tip: Tip): Boolean {
        _thanks.value = false
        val params = BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(
            BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(tip.details).build()
        )).build()
        return billing?.launchBillingFlow(activity, params)?.responseCode == BillingClient.BillingResponseCode.OK
    }

    fun dismissThanks() { _thanks.value = false }
}

fun initSupport(activity: Activity) = Support.init(activity)

/** Settings section: "Support PrintScan Pro" with the tip amounts from Google Play. */
@Composable
fun SupportSection() {
    val ctx = LocalContext.current
    val tips by Support.tips.collectAsState()
    val supporter by Support.supporter.collectAsState()
    val thanks by Support.thanks.collectAsState()
    var note by remember { mutableStateOf<String?>(null) }
    val activity = remember(ctx) { ctx.findActivity() }

    Text("❤️ " + stringResource(R.string.support_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.support_body), style = MaterialTheme.typography.bodySmall)
    if (supporter) Text(stringResource(R.string.support_supporter), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
    if (tips.isEmpty()) Text(stringResource(R.string.support_unavailable), style = MaterialTheme.typography.bodySmall)
    else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val labels = listOf("☕", "🍵", "🎁")
        tips.forEachIndexed { i, t ->
            OutlinedButton(modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp), onClick = {
                note = null
                if (activity == null || !Support.tip(activity, t)) note = ctx.getString(R.string.support_unavailable)
            }) { Text(labels.getOrElse(i) { "❤️" } + " " + t.price, maxLines = 1) }
        }
    }
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

    if (thanks) AlertDialog(onDismissRequest = Support::dismissThanks,
        title = { Text(stringResource(R.string.support_thanks_title)) },
        text = { Text(stringResource(R.string.support_thanks_body)) },
        confirmButton = { TextButton(onClick = Support::dismissThanks) { Text(stringResource(R.string.ok)) } })
}

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
    return null
}
