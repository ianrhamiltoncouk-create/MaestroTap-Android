package com.maestrotap.app

import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.BillingClientStateListener
import android.app.Activity
import android.content.Context
import android.util.Log
import com.android.billingclient.api.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.Result
import kotlin.coroutines.resume

class ProVersionManager(
    private val context: Context,
    private val externalScope: CoroutineScope // Use an external scope for billing operations
) : BillingClientStateListener, PurchasesUpdatedListener {

    private val TAG = "ProVersionManager"

    // BillingClient instance
    private lateinit var billingClient: BillingClient

    // Product ID for the Pro version
    private var proProductId: String = "pro_version_maestrotap"

    // StateFlow to observe the Pro status
    private val _isProVersion = MutableStateFlow(false)
    val isProVersion: StateFlow<Boolean> = _isProVersion.asStateFlow()

    // --- Developer override for testing ---
    var forceFreeMode = false

    init {
        billingClient = BillingClient.newBuilder(context)
            .setListener(this)           // MUST be PurchasesUpdatedListener
            .enablePendingPurchases(
               PendingPurchasesParams.newBuilder()
                 .enableOneTimeProducts()
                 .build()
            )                            // v8 requires parameters
            .enableAutoServiceReconnection()   // no parameters
            .build()
    }
    // --- Public methods ---

    fun startConnection() {
        checkProStatus()
    }

    fun checkProStatus() {
        if (forceFreeMode) {
            _isProVersion.value = false
            Log.d(TAG, "Developer override: Forcing free mode.")
            return
        }

        externalScope.launch {
            val prefs = context.getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
            val hasPromo = prefs.getBoolean("is_pro_promo", false)
            if (hasPromo) {
                _isProVersion.value = true
                Log.d(TAG, "Pro version unlocked via promo code.")
            } else {
                Log.d(TAG, "No promo code found. Connecting to billing service.")
                billingClient.startConnection(this@ProVersionManager)
            }
        }
    }

    override fun onBillingSetupFinished(billingResult: BillingResult) {
        if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
            Log.d(TAG, "Billing setup successful. Querying purchases.")
            externalScope.launch {
                queryPurchases()
            }
        } else {
            Log.e(TAG, "Billing setup failed: ${billingResult.debugMessage} (Code: ${billingResult.responseCode})")
        }
    }


    override fun onBillingServiceDisconnected() {
        Log.w(TAG, "Billing service disconnected. Trying to reconnect...")
        // Try to restart the connection on a delay
        billingClient.startConnection(this)
    }

    // --- PurchasesUpdatedListener implementation ---

    override fun onPurchasesUpdated(billingResult: BillingResult, purchases: List<Purchase>?) {
        if (billingResult.responseCode == BillingClient.BillingResponseCode.OK && purchases != null) {
            for (purchase in purchases) {
                handlePurchase(purchase)
            }
        } else if (billingResult.responseCode == BillingClient.BillingResponseCode.USER_CANCELED) {
            Log.d(TAG, "User canceled the purchase.")
        } else {
            Log.e(TAG, "Error during purchase: ${billingResult.debugMessage} (Code: ${billingResult.responseCode})")
        }
    }

    // --- Private helper methods ---

    private fun handlePurchase(purchase: Purchase) {
        if (purchase.products.contains(proProductId) && purchase.purchaseState == Purchase.PurchaseState.PURCHASED) {
            if (!purchase.isAcknowledged) {
                // Acknowledge the purchase
                val acknowledgePurchaseParams = AcknowledgePurchaseParams.newBuilder()
                    .setPurchaseToken(purchase.purchaseToken)
                billingClient.acknowledgePurchase(acknowledgePurchaseParams.build()) { billingResult ->
                    if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                        Log.d(TAG, "Pro purchase acknowledged.")
                        _isProVersion.value = true
                    } else {
                        Log.e(TAG, "Failed to acknowledge Pro purchase: ${billingResult.debugMessage}")
                    }
                }
            } else {
                // Already acknowledged
                Log.d(TAG, "Pro purchase already acknowledged.")
                _isProVersion.value = true
            }
        } else {
            Log.d(TAG, "Not a Pro purchase or not in PURCHASED state: ${purchase.products}")
        }
    }

    private suspend fun queryPurchases() {
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.INAPP) // Or .SUBS

        val purchasesResult = suspendCancellableCoroutine { continuation ->
            billingClient.queryPurchasesAsync(params.build()) { billingResult, purchases ->
                if (continuation.isActive) {
                    continuation.resume(PurchasesResult(billingResult, purchases ?: emptyList()))
                }
            }
        }

        if (purchasesResult.billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
            purchasesResult.purchasesList.let { purchasesList ->
                var proPurchaseFound = false
                for (purchase in purchasesList) {
                    if (purchase.products.contains(proProductId)) {
                        proPurchaseFound = true
                        // Check for acknowledgment, then update _isProVersion
                        if (!purchase.isAcknowledged) {
                            val acknowledgePurchaseParams = AcknowledgePurchaseParams.newBuilder()
                                .setPurchaseToken(purchase.purchaseToken)
                            billingClient.acknowledgePurchase(acknowledgePurchaseParams.build()) { ackResult ->
                                if (ackResult.responseCode == BillingClient.BillingResponseCode.OK) {
                                    _isProVersion.value = true
                                    Log.d(TAG, "Restored and acknowledged Pro purchase.")
                                } else {
                                    Log.e(
                                        TAG,
                                        "Failed to acknowledge restored Pro purchase: ${ackResult.debugMessage}"
                                    )
                                }
                            }
                        } else {
                            _isProVersion.value = true
                            Log.d(TAG, "Restored Pro purchase is already acknowledged.")
                        }
                        break // Found Pro purchase, no need to check further
                    }
                }
                if (!proPurchaseFound) {
                    _isProVersion.value = false
                    Log.d(TAG, "No active Pro purchase found.")
                }
            }
        } else {
            _isProVersion.value = false // No active Pro purchase found
            Log.d(TAG, "No active Pro purchase found.")
        }
    }

    fun launchPurchaseFlow(activity: Activity) {
        if (!billingClient.isReady) {
            Log.e(TAG, "BillingClient is not ready. Try again later.")
            return
        }

        if (proProductId.isBlank()) {
            Log.e(TAG, "Pro Product ID is not set. Cannot launch purchase flow.")
            return
        }

        // Query for product details before launching purchase flow
        val productList = listOf(
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(proProductId)
                .setProductType(BillingClient.ProductType.INAPP) // Or .SUBS for subscriptions
                .build()
        )

        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(productList)

        billingClient.queryProductDetailsAsync(params.build()) { billingResult, queryProductDetailsResult ->
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                val productDetailsList = queryProductDetailsResult.productDetailsList
                if (productDetailsList.isNotEmpty()) {
                    val productDetails = productDetailsList[0]
                    val productDetailsParamsList = listOf(
                        BillingFlowParams.ProductDetailsParams.newBuilder()
                            .setProductDetails(productDetails)
                            .build()
                    )
                    val billingFlowParams = BillingFlowParams.newBuilder()
                        .setProductDetailsParamsList(productDetailsParamsList)
                        .build()

                    billingClient.launchBillingFlow(activity, billingFlowParams)
                }
            } else {
                Log.e(
                    TAG,
                    "Failed to get product details for $proProductId. Response Code: ${billingResult.responseCode}"
                )
            }
        }
    }
}