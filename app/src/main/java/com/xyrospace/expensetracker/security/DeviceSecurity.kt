package com.xyrospace.expensetracker.security

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.annotation.RequiresApi
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** What the phone itself can confirm. Fingerprints never reach the app, only the answer does. */
class DeviceSecurity @Inject constructor(@ApplicationContext private val context: Context) {
    private val keyguard = context.getSystemService(KeyguardManager::class.java)

    val hasScreenLock: Boolean get() = keyguard.isDeviceSecure

    /** False when the phone has no sensor, or nothing is enrolled for this Android user. */
    fun canUseBiometrics(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val manager = context.getSystemService(BiometricManager::class.java) ?: return false
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        } else {
            @Suppress("DEPRECATION")
            manager.canAuthenticate()
        }
        return result == BiometricManager.BIOMETRIC_SUCCESS
    }

    /** Android's own screen asking for the phone's PIN, pattern or password. */
    @Suppress("DEPRECATION") // The replacement needs Android 11; this one works on every version.
    fun confirmScreenLockIntent(): Intent? = keyguard.createConfirmDeviceCredentialIntent(
        "Forgot your app PIN?",
        "Unlock with your phone's screen lock to turn the app lock off.",
    )
}

/** Shows Android's fingerprint prompt. Cancel the result to take it away. */
@RequiresApi(Build.VERSION_CODES.Q)
fun showBiometricPrompt(activity: Activity, onSuccess: () -> Unit): CancellationSignal {
    val cancellation = CancellationSignal()
    val builder = BiometricPrompt.Builder(activity)
        .setTitle("Unlock Expense Tracker")
        .setNegativeButton("Use PIN", activity.mainExecutor) { _, _ -> }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
    }
    builder.build().authenticate(
        cancellation,
        activity.mainExecutor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (!cancellation.isCanceled) onSuccess()
            }
        },
    )
    return cancellation
}
