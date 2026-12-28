package app.uprint.android

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

/** Pure helpers for QR / barcode scan results (directly unit-testable). */
object QrScannerHelpers {
    private val WEB_URL = Regex("""^https?://\S+$""", RegexOption.IGNORE_CASE)

    fun isWebUrl(text: String): Boolean = WEB_URL.matches(text.trim())
}

/**
 * Launches Google Play services' on-device QR / barcode scanner: zero CAMERA permission and no
 * bundled model weight. Calls [onResult] with the decoded string, or [onError] if unavailable.
 */
@Composable
fun rememberQrScanner(
    onResult: (String) -> Unit,
    onError: (String) -> Unit,
): () -> Unit {
    val ctx = LocalContext.current
    return remember(ctx) {
        {
            val options = GmsBarcodeScannerOptions.Builder()
                .enableAutoZoom()
                .build()
            GmsBarcodeScanning.getClient(ctx, options).startScan()
                .addOnSuccessListener { barcode ->
                    val value = barcode.rawValue?.trim().orEmpty()
                    if (value.isNotEmpty()) onResult(value)
                }
                .addOnFailureListener { e ->
                    onError(e.message ?: e.javaClass.simpleName)
                }
        }
    }
}
