package app.uprint.android

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.annotation.RequiresApi
import java.io.File
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Auth-bound vault unlock: BiometricPrompt authorizes a Keystore cipher, which unwraps the data
 * key from [VaultKeyring] (first run migrates the entries with [VaultMigration]).
 */
internal object VaultAuth {
    /** Enabled: uses hardware-backed BiometricPrompt/device credential when the device is secured. */
    const val ENABLED = true

    /** True if the device has a lock screen or strong biometric suitable for CryptoObject auth. */
    fun canUseAuthPrompt(ctx: Context): Boolean = when {
        Build.VERSION.SDK_INT >= 30 -> {
            val bm = ctx.getSystemService(BiometricManager::class.java) ?: return false
            bm.canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            ) == BiometricManager.BIOMETRIC_SUCCESS
        }
        Build.VERSION.SDK_INT >= 28 -> ctx.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true
        else -> false
    }

    fun launch(ctx: Context, scope: CoroutineScope, onUnlocked: (SecretKey) -> Unit, onMessage: (String) -> Unit) {
        val activity = ctx.hostActivity() ?: return onMessage("No activity")
        if (Build.VERSION.SDK_INT < 28) return onMessage("Requires Android 9")
        val dir = File(ctx.filesDir, "vault")
        val title = ctx.getString(R.string.vault_title)
        val subtitle = ctx.getString(R.string.vault_unlock_body)
        scope.launch {
            if (VaultKeyring.exists(dir)) {
                val opened = withContext(Dispatchers.IO) { runCatching { VaultKeyring.openForUnwrap(dir) } }
                opened.onFailure { onMessage(it.message ?: "Vault error"); return@launch }
                val (iv, input) = opened.getOrThrow()
                val cipher = withContext(Dispatchers.IO) { runCatching { VaultAuthKey.decryptCipher(iv) } }
                cipher.onFailure { input.close(); onMessage(it.message ?: "Key error"); return@launch }
                authenticate(activity, cipher.getOrThrow(), title, subtitle,
                    onSuccess = { authorized ->
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { runCatching { VaultKeyring.unwrap(input, authorized) } }
                            r.onSuccess { key -> onUnlocked(key) }.onFailure { onMessage(it.message ?: "Unlock failed") }
                        }
                    },
                    onError = { msg -> input.close(); onMessage(msg) })
            } else {
                val cipher = withContext(Dispatchers.IO) {
                    runCatching { Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, VaultAuthKey.get()) } }
                }
                cipher.onFailure { onMessage(it.message ?: "Key error"); return@launch }
                authenticate(activity, cipher.getOrThrow(), title, subtitle,
                    onSuccess = { authorized ->
                        scope.launch {
                            val r = withContext(Dispatchers.IO) {
                                runCatching {
                                    val newKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
                                    VaultMigration.rekey(dir, VaultKey.get(), newKey)
                                    VaultKeyring.wrap(dir, newKey, authorized)
                                    newKey
                                }
                            }
                            r.onSuccess { key -> onUnlocked(key) }.onFailure { onMessage(it.message ?: "Setup failed") }
                        }
                    },
                    onError = { msg -> onMessage(msg) })
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun authenticate(
        activity: Activity,
        cipher: Cipher,
        title: String,
        subtitle: String,
        onSuccess: (Cipher) -> Unit,
        onError: (String) -> Unit,
    ) {
        val builder = BiometricPrompt.Builder(activity).setTitle(title).setSubtitle(subtitle)
        when {
            Build.VERSION.SDK_INT >= 30 -> builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
            Build.VERSION.SDK_INT >= 29 -> {
                @Suppress("DEPRECATION")
                builder.setDeviceCredentialAllowed(true)
            }
            else -> builder.setNegativeButton("Cancel", activity.mainExecutor) { _, _ -> }
        }
        builder.build().authenticate(
            BiometricPrompt.CryptoObject(cipher),
            CancellationSignal(),
            activity.mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val authorized = result.cryptoObject?.cipher
                    if (authorized != null) onSuccess(authorized) else onError("No authorized cipher")
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onError(errString.toString())
                }
            },
        )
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
