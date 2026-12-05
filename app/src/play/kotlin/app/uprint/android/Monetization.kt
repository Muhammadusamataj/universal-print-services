package app.uprint.android

import android.app.Activity
import android.content.Context
import android.util.Log
import android.view.ViewGroup
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.android.billingclient.api.*
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.MobileAds
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Play build: free with a small banner ad; a one-time in-app purchase ("remove_ads") removes the ads for good.
 * Every feature stays free. Ads are only requested after Google's consent form (UMP) allows it.
 * No full-screen ads, and no ads while printing.
 */
object Monetization {
    private const val TAG = "Monetization"
    const val PRODUCT_ID = "remove_ads"
    private const val PREFS = "pro"

    private val _pro = MutableStateFlow(false)
    /** True once "Remove ads" is owned (cached, then confirmed with Play on each start). */
    val pro: StateFlow<Boolean> = _pro
    private val _canShowAds = MutableStateFlow(false)
    /** True when consent allows ad requests and the Ads SDK is ready. */
    val canShowAds: StateFlow<Boolean> = _canShowAds
    private val _price = MutableStateFlow<String?>(null)
    val price: StateFlow<String?> = _price
    private val _privacyOptionsRequired = MutableStateFlow(false)
    val privacyOptionsRequired: StateFlow<Boolean> = _privacyOptionsRequired

    private val adsStarted = AtomicBoolean(false)
    private var billing: BillingClient? = null
    private var details: ProductDetails? = null
    private lateinit var consent: ConsentInformation

    /** Call from MainActivity.onCreate. */
    fun init(activity: Activity) {
        val app = activity.applicationContext
        _pro.value = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("owned", false)
        startBilling(app)

        // Consent first (GDPR/US states); Google shows its form only where it is required.
        consent = UserMessagingPlatform.getConsentInformation(activity)
        consent.requestConsentInfoUpdate(activity, ConsentRequestParameters.Builder().build(), {
            UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { err ->
                if (err != null) Log.w(TAG, "consent form: ${err.message}")
                afterConsent(activity)
            }
        }, { err -> Log.w(TAG, "consent info: ${err.message}"); afterConsent(activity) })
        // Consent from an earlier session lets ads start without waiting for the network.
        if (consent.canRequestAds()) afterConsent(activity)
    }

    private fun afterConsent(activity: Activity) {
        _privacyOptionsRequired.value =
            consent.privacyOptionsRequirementStatus == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
        if (!consent.canRequestAds() || _pro.value) return
        if (adsStarted.compareAndSet(false, true)) {
            MobileAds.initialize(activity.applicationContext) { _canShowAds.value = true }
        }
    }

    /** "Privacy options" in Settings: lets the user change their ad consent at any time. */
    fun showPrivacyOptions(activity: Activity) {
        UserMessagingPlatform.showPrivacyOptionsForm(activity) { err -> if (err != null) Log.w(TAG, "privacy options: ${err.message}") }
    }

    // ---- Google Play Billing: one-time "remove_ads" ----

    private fun startBilling(app: Context) {
        if (billing != null) return
        val client = BillingClient.newBuilder(app)
            .setListener { result, purchases -> if (result.responseCode == BillingClient.BillingResponseCode.OK) handle(app, purchases.orEmpty()) }
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .enableAutoServiceReconnection()
            .build()
        billing = client
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode != BillingClient.BillingResponseCode.OK) { Log.i(TAG, "billing unavailable: ${result.debugMessage}"); return }
                refreshPurchases(app)
                loadProduct()
            }
            override fun onBillingServiceDisconnected() {}
        })
    }

    private fun refreshPurchases(app: Context) {
        billing?.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()) { result, purchases ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                val owned = purchases.any { PRODUCT_ID in it.products && it.purchaseState == Purchase.PurchaseState.PURCHASED }
                setOwned(app, owned) // also clears it after a refund
                handle(app, purchases)
            }
        }
    }

    private fun loadProduct() {
        val params = QueryProductDetailsParams.newBuilder().setProductList(listOf(
            QueryProductDetailsParams.Product.newBuilder().setProductId(PRODUCT_ID).setProductType(BillingClient.ProductType.INAPP).build()
        )).build()
        billing?.queryProductDetailsAsync(params) { result, list ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK) return@queryProductDetailsAsync
            details = list.productDetailsList.firstOrNull()
            _price.value = details?.oneTimePurchaseOfferDetails?.formattedPrice
        }
    }

    private fun handle(app: Context, purchases: List<Purchase>) {
        purchases.filter { PRODUCT_ID in it.products && it.purchaseState == Purchase.PurchaseState.PURCHASED }.forEach { p ->
            setOwned(app, true)
            if (!p.isAcknowledged) billing?.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(p.purchaseToken).build()) { r ->
                Log.i(TAG, "acknowledge: ${r.responseCode}")
            }
        }
    }

    private fun setOwned(app: Context, owned: Boolean) {
        _pro.value = owned
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("owned", owned).apply()
    }

    /** Opens Google Play's purchase sheet. Returns false when the product is not available (yet). */
    fun buy(activity: Activity): Boolean {
        val d = details ?: return false
        val params = BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(
            BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(d).build()
        )).build()
        return billing?.launchBillingFlow(activity, params)?.responseCode == BillingClient.BillingResponseCode.OK
    }

    /** "Restore purchase": asks Play again (e.g. after reinstalling). */
    fun restore(context: Context) { context.applicationContext.let { refreshPurchases(it) } }
}

fun initMonetization(activity: Activity) = Monetization.init(activity)

/** Small anchored banner at the bottom of a screen; nothing for Pro users or without consent. */
@Composable
fun AdBanner(modifier: Modifier = Modifier) {
    val pro by Monetization.pro.collectAsState()
    val ready by Monetization.canShowAds.collectAsState()
    if (pro || !ready) return
    val width = LocalConfiguration.current.screenWidthDp
    AndroidView(
        modifier = modifier.fillMaxWidth(),
        factory = { ctx ->
            AdView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setAdSize(AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(ctx, width))
                adUnitId = BuildConfig.ADMOB_BANNER_ID
                loadAd(AdRequest.Builder().build())
            }
        },
        onRelease = { it.destroy() },
    )
}

/** Settings section: buy / restore "Remove ads", and ad privacy options. */
@Composable
fun MonetizationSettings() {
    val ctx = LocalContext.current
    val pro by Monetization.pro.collectAsState()
    val price by Monetization.price.collectAsState()
    val privacy by Monetization.privacyOptionsRequired.collectAsState()
    var note by remember { mutableStateOf<String?>(null) }
    val activity = ctx.findActivityOrNull()

    Text(stringResource(R.string.pro_title), style = MaterialTheme.typography.titleMedium)
    if (pro) Text(stringResource(R.string.pro_owned), color = MaterialTheme.colorScheme.primary)
    else {
        Text(stringResource(R.string.pro_body), style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = {
                if (activity == null || !Monetization.buy(activity)) note = ctx.getString(R.string.pro_unavailable)
            }) { Text(price?.let { stringResource(R.string.pro_buy_price, it) } ?: stringResource(R.string.pro_buy)) }
            TextButton(onClick = { Monetization.restore(ctx); note = ctx.getString(R.string.pro_restoring) }) { Text(stringResource(R.string.pro_restore)) }
        }
    }
    if (privacy && activity != null) OutlinedButton(onClick = { Monetization.showPrivacyOptions(activity) }) { Text(stringResource(R.string.ad_privacy)) }
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

private fun Context.findActivityOrNull(): Activity? {
    var c: Context? = this
    while (c is android.content.ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
    return null
}
