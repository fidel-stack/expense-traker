package com.xyrospace.expensetracker.sms

import android.util.Log
import com.xyrospace.expensetracker.BuildConfig

/**
 * Temporary, DEBUG-only diagnostics for the SMS ingestion path.
 *
 * These logs answer "does the receiver actually fire, and where does the pipeline stop" while
 * live-testing. By design they carry nothing identifying or financial: no message body, phone
 * number, sender ID, transaction code, recipient, amount, balance or Fuliza figure.
 *
 * Every call site is wrapped in `if (BuildConfig.DEBUG)` so a release build does not contain the
 * message constants or the gate mapping at all. [enabled] additionally keeps the calls inert in
 * local JVM unit tests, which cannot call `android.util.Log`.
 */
internal object SmsDiagnostics {
    private const val TAG = "ExpenseTrackerSms"

    /**
     * True when diagnostics are active: a debug build running on a real Android runtime.
     * Always false on a plain JVM unit test, where `android.util.Log` is a stub that throws.
     */
    val enabled: Boolean = BuildConfig.DEBUG && isRunningOnDevice()

    /**
     * Logs [message] when diagnostics are active.
     *
     * The `BuildConfig.DEBUG` check is a compile-time constant, so release builds drop this body
     * and the caller's `if (BuildConfig.DEBUG)` block entirely.
     */
    fun log(message: String) {
        if (BuildConfig.DEBUG && enabled) {
            // Info, not Debug: several OEM builds (including ColorOS) ship per-app log levels that
            // drop DEBUG lines from user apps, which makes a receiver appear to never fire.
            Log.i(TAG, message)
        }
    }

    /**
     * Fixed, non-sensitive description of which ingestion gate rejected a message. Contains no
     * sender, number, code, recipient or amount — only *which* gate fired.
     */
    fun gateDescription(reason: SmsIngestIgnoreReason): String = when (reason) {
        SmsIngestIgnoreReason.MONITORING_DISABLED -> "SMS monitoring disabled"
        SmsIngestIgnoreReason.PERMISSION_NOT_GRANTED -> "RECEIVE_SMS permission unavailable"
        SmsIngestIgnoreReason.SENDER_NOT_ALLOWED -> "sender rejected by allowlist"
        SmsIngestIgnoreReason.SENDER_MISSING -> "sender rejected by allowlist"
        SmsIngestIgnoreReason.INCONSISTENT_SENDER -> "inconsistent multipart sender"
        SmsIngestIgnoreReason.NO_SEGMENTS -> "no segments"
    }

    /** True when running on an Android runtime (device/emulator) rather than a plain JVM. */
    private fun isRunningOnDevice(): Boolean = runCatching {
        Class.forName("android.os.Build")
        android.os.Build.VERSION.SDK_INT > 0
    }.getOrDefault(false)
}