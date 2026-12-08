package com.xyrospace.expensetracker.sms

import com.xyrospace.expensetracker.data.preferences.SmsPreferencesRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/**
 * Orchestrates monitoring preference, live permission state, sender allowlisting and the future
 * parser boundary. Preferences are read from DataStore for every broadcast so disabling tracking,
 * revoking permission or removing a sender takes effect immediately without a restart.
 */
@Singleton
class SmsMonitoringCoordinator @Inject constructor(
    private val preferencesRepository: SmsPreferencesRepository,
    private val permissionChecker: SmsPermissionChecker,
    private val messageHandler: SmsMessageHandler,
) {
    /**
     * Runs the ingestion gates and, when the message is eligible, dispatches it to the handler.
     *
     * @param onIgnored called with a static, non-sensitive reason for every gate that rejected the
     *   message. It never receives content, sender data or the parsed message.
     * @return true only when the message was eligible and dispatched to [messageHandler].
     */
    suspend fun process(
        broadcast: IncomingSmsBroadcast,
        onIgnored: (SmsIngestIgnoreReason) -> Unit = {},
    ): Boolean {
        val preferences = preferencesRepository.state.first()

        if (!preferences.monitoringEnabled) {
            onIgnored(SmsIngestIgnoreReason.MONITORING_DISABLED)
            return false
        }
        if (!permissionChecker.isGranted()) {
            onIgnored(SmsIngestIgnoreReason.PERMISSION_NOT_GRANTED)
            return false
        }

        val decision = SmsIngestPolicy.evaluate(
            monitoringEnabled = preferences.monitoringEnabled,
            permissionGranted = permissionChecker.isGranted(),
            allowedSenders = preferences.allowedSenders,
            segments = broadcast.identities,
        )
        if (decision !is SmsIngestDecision.Eligible) {
            val ignored = decision as SmsIngestDecision.Ignored
            onIgnored(ignored.reason)
            return false
        }

        // Eligible: the caller observes this through the returned value (processing started).
        messageHandler.onEligibleMessage(
            EligibleSmsMessage(
                sender = decision.sender,
                receivedAtMillis = decision.receivedAtMillis,
                bodyReader = broadcast::readJoinedBody,
            ),
        )
        return true
    }
}
