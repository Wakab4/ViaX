package moe.via.browser.feature.privacy

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import moe.via.browser.R
import moe.via.browser.ui.message.BrowserMessages
import java.util.concurrent.atomic.AtomicLong

/**
 * Fresh device-owner verification for privacy-locked content. Unlike password auto-fill, privacy
 * locks never reuse a cached confirmation window across lock cycles.
 */
@Suppress("DEPRECATION")
class PrivacyAuthentication(private val activity: Activity) {
    private var signal: CancellationSignal? = null
    private var launcher: ActivityResultLauncher<android.content.Intent>? = null
    private var generation = 0L
    private var disposed = false

    var isPrompting = false
        private set

    fun authenticate(
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onCancelled: () -> Unit = {},
    ) {
        if (disposed || activity.isFinishing || activity.isDestroyed) return
        if (!ensureDeviceSecure(activity)) {
            onCancelled()
            return
        }
        cancel()
        val current = ++generation
        isPrompting = true
        try {
            val builder = BiometricPrompt.Builder(activity).setTitle(title).setSubtitle(subtitle)
            when {
                Build.VERSION.SDK_INT >= 30 -> builder.setAllowedAuthenticators(
                    BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL,
                )
                Build.VERSION.SDK_INT >= 29 -> builder.setDeviceCredentialAllowed(true)
                else -> builder.setNegativeButton(activity.getString(R.string.ui_device_credentials), activity.mainExecutor) { _, _ ->
                    if (current == generation) launchCredential(current, title, subtitle, onSuccess, onCancelled)
                }
            }
            val cancellation = CancellationSignal().also { signal = it }
            builder.build().authenticate(cancellation, activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (current != generation) return
                    finish()
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (current != generation) return
                    when (errorCode) {
                        1, 11, 12, 14 -> launchCredential(current, title, subtitle, onSuccess, onCancelled)
                        5, 10, 13 -> {
                            finish()
                            onCancelled()
                        }
                        else -> {
                            finish()
                            if (errString.isNotBlank()) BrowserMessages.show(activity, errString.toString())
                            onCancelled()
                        }
                    }
                }
            })
        } catch (_: Exception) {
            if (current == generation) launchCredential(current, title, subtitle, onSuccess, onCancelled)
        }
    }

    private fun launchCredential(
        current: Long,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onCancelled: () -> Unit,
    ) {
        signal?.cancel()
        signal = null
        val keyguard = activity.getSystemService(KeyguardManager::class.java)
        val intent = if (keyguard?.isDeviceSecure == true) {
            keyguard.createConfirmDeviceCredentialIntent(title, subtitle)
        } else null
        val component = activity as? ComponentActivity
        if (intent == null || component == null) {
            finish()
            BrowserMessages.show(activity, R.string.privacy_lock_setup_required)
            onCancelled()
            return
        }
        val key = "privacy_auth_${keys.incrementAndGet()}"
        val registered = component.activityResultRegistry.register(
            key,
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            if (current != generation) return@register
            val succeeded = result.resultCode == Activity.RESULT_OK
            finish()
            if (succeeded) onSuccess() else onCancelled()
        }
        launcher = registered
        try {
            registered.launch(intent)
        } catch (_: Exception) {
            finish()
            BrowserMessages.show(activity, R.string.ui_device_credentials_error)
            onCancelled()
        }
    }

    private fun finish() {
        isPrompting = false
        signal = null
        launcher?.unregister()
        launcher = null
    }

    fun cancel() {
        generation++
        isPrompting = false
        signal?.cancel()
        signal = null
        launcher?.unregister()
        launcher = null
    }

    fun dispose() {
        disposed = true
        cancel()
    }

    companion object {
        private val keys = AtomicLong()

        fun isDeviceSecure(context: Context): Boolean =
            context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

        fun ensureDeviceSecure(activity: Activity): Boolean {
            if (isDeviceSecure(activity)) return true
            BrowserMessages.show(activity, R.string.privacy_lock_setup_required)
            return false
        }

        fun verify(
            activity: Activity,
            title: String,
            subtitle: String,
            onSuccess: () -> Unit,
            onCancelled: () -> Unit = {},
        ) {
            val helper = PrivacyAuthentication(activity)
            helper.authenticate(
                title,
                subtitle,
                onSuccess = {
                    helper.dispose()
                    onSuccess()
                },
                onCancelled = {
                    helper.dispose()
                    onCancelled()
                },
            )
        }
    }
}
