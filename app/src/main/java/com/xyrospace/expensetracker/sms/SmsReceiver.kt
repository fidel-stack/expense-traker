package com.xyrospace.expensetracker.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.xyrospace.expensetracker.BuildConfig
import dagger.hilt.android.AndroidEntryPoint
import java.util.concurrent.CancellationException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Receives new incoming SMS notifications. The receiver itself performs no filtering decisions:
 * it validates the broadcast action, decodes metadata with the platform API and hands the message
 * to [SmsMonitoringCoordinator], which gates on preference, permission and sender allowlist before
 * any content is touched.
 */
@AndroidEntryPoint
class SmsReceiver : BroadcastReceiver() {

    @Inject
    lateinit var coordinator: SmsMonitoringCoordinator

    override fun onReceive(context: Context, intent: Intent) {
        if (BuildConfig.DEBUG) {
            SmsDiagnostics.log("SMS_RECEIVED receiver invoked")
        }

        // Gate 1: the broadcast must be the system SMS_RECEIVED action.
        if (intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) {
            if (BuildConfig.DEBUG) {
                SmsDiagnostics.log("Ignored: unexpected broadcast action")
            }
            return
        }

        // Gate 2..n are evaluated in the coordinator, which also decides whether the handler runs.
        val broadcast = SmsBroadcastReader.read(intent)
        if (broadcast == null) {
            if (BuildConfig.DEBUG) {
                SmsDiagnostics.log("Ignored: malformed or unreadable SMS broadcast")
            }
            return
        }

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                val started = coordinator.process(broadcast) { reason ->
                    // TEMP DEBUG-ONLY: which gate rejected the message. Static, non-sensitive text.
                    if (BuildConfig.DEBUG) {
                        SmsDiagnostics.log("Ignored: ${SmsDiagnostics.gateDescription(reason)}")
                    }
                }
                if (started) {
                    if (BuildConfig.DEBUG) {
                        SmsDiagnostics.log("Message processing started")
                    }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                // Discard unsafe or malformed messages without exposing their content.
                if (BuildConfig.DEBUG) {
                    SmsDiagnostics.log("Message processing failed")
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}