package com.xyrospace.expensetracker.sms

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Telephony
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.xyrospace.expensetracker.data.preferences.SmsPreferencesRepository
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device-side test for the temporary SMS diagnostics.
 *
 * The instrumentation runner executes on the device in a debug build, so [SmsDiagnostics.enabled]
 * is true and the real logging path is the one the live test will use. These tests pin the two
 * properties that matter: (a) the gate decisions are reported with a static, non-sensitive
 * description, and (b) nothing derived from the message content can leak into a diagnostic.
 */
@RunWith(AndroidJUnit4::class)
class SmsDiagnosticsInstrumentationTest {

    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var repository: SmsPreferencesRepository

    @Before
    fun setUp() {
        dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        // Preferences survive in the cache directory between runs, so start from a known state:
        // otherwise the "monitoring disabled" case sees the previous run's enabled preference.
        val preferencesFile = File(
            InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            "diagnostics_test.preferences_pb",
        )
        preferencesFile.delete()
        repository = SmsPreferencesRepository(
            PreferenceDataStoreFactory.create(scope = dataStoreScope) { preferencesFile },
        )
    }

    @After
    fun tearDown() {
        dataStoreScope.cancel()
    }

    @Test
    fun enabledIsTrueOnDeviceInADebugBuild() {
        // Proves the real Android logging path (not the JVM stub) is active for the live test.
        assertTrue("diagnostics must be enabled in a debug build on-device", SmsDiagnostics.enabled)
        // Emits one real line from the app process, so `adb logcat -s ExpenseTrackerSms:D` can be
        // confirmed to show this app's own diagnostics and not just shell-injected messages.
        SmsDiagnostics.log("diagnostics self-test")
    }

    @Test
    fun manifestRegistersReceiverForTheRealSmsReceivedAction() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val packageManager = context.packageManager

        // The intent filter must name the exact platform constant. A near-miss string such as
        // "android.intent.action.SMS_RECEIVED" registers fine but never matches the broadcast.
        val resolved = packageManager.queryBroadcastReceivers(
            Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION).setPackage(context.packageName),
            0,
        ).map { it.activityInfo.name }
        assertTrue(
            "SMS_RECEIVED must resolve to SmsReceiver, resolved=$resolved",
            resolved.contains(SmsReceiver::class.java.name),
        )

        // Export must stay on (the system sender is external) and the receiver must not demand a
        // sender permission: BROADCAST_SMS is only for an SMS_DELIVER receiver.
        val info = packageManager.getReceiverInfo(
            ComponentName(context, SmsReceiver::class.java),
            PackageManager.ComponentInfoFlags.of(0),
        )
        assertTrue("SmsReceiver must be exported", info.exported)
        assertEquals("SmsReceiver must not require a sender permission", null, info.permission)

        // The manifest must declare RECEIVE_SMS; the runtime grant is a user decision and is not
        // asserted here so the test does not depend on the state of a particular device.
        val requested = packageManager
            .getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()))
            .requestedPermissions
            .orEmpty()
        assertTrue(
            "manifest must declare RECEIVE_SMS, declared=${requested.toList()}",
            requested.contains(Manifest.permission.RECEIVE_SMS),
        )
    }

    @Test
    fun eachGateReportsAStaticNonSensitiveReason() = runBlocking {
        val coordinator = SmsMonitoringCoordinator(
            preferencesRepository = repository,
            permissionChecker = SmsPermissionChecker { true },
            messageHandler = RecordingHandler(),
        )

        // Monitoring disabled.
        val disabled = mutableListOf<SmsIngestIgnoreReason>()
        coordinator.process(broadcast("MPESA", "Ksh500 sent to 0712345678 on 5/10/26")) {
            disabled += it
        }
        assertEquals(listOf(SmsIngestIgnoreReason.MONITORING_DISABLED), disabled)

        // Permission unavailable.
        repository.setMonitoringEnabled(true)
        val noPermission = mutableListOf<SmsIngestIgnoreReason>()
        SmsMonitoringCoordinator(
            preferencesRepository = repository,
            permissionChecker = SmsPermissionChecker { false },
            messageHandler = RecordingHandler(),
        ).process(broadcast("MPESA", "Ksh500 sent to 0712345678 on 5/10/26")) {
            noPermission += it
        }
        assertEquals(listOf(SmsIngestIgnoreReason.PERMISSION_NOT_GRANTED), noPermission)

        // Sender rejected by the allowlist.
        val rejected = mutableListOf<SmsIngestIgnoreReason>()
        coordinator.process(broadcast("UNKNOWN_SENDER", "Ksh500 sent to 0712345678")) {
            rejected += it
        }
        assertEquals(listOf(SmsIngestIgnoreReason.SENDER_NOT_ALLOWED), rejected)

        // Sender accepted and dispatched (reported via the return value).
        val started = coordinator.process(broadcast("MPESA", "Ksh500 sent to 0712345678")) { }
        assertTrue("eligible message must report processing started", started)
    }

    @Test
    fun gateDescriptionsNeverContainMessageContent() {
        val sample = "Ksh500 sent to 0712345678 on 5/10/26"
        SmsIngestIgnoreReason.entries.forEach { reason ->
            val description = SmsDiagnostics.gateDescription(reason)
            assertTrue("empty description for $reason", description.isNotBlank())
            // A gate description must not echo any message content or numeric data.
            assertTrue("description leaked content: $description", !description.contains(sample))
            assertTrue("description contained a digit: $description", description.none(Char::isDigit))
        }
    }

    private fun broadcast(sender: String, vararg bodies: String): IncomingSmsBroadcast =
        IncomingSmsBroadcast(
            bodies.map { body ->
                IncomingSmsSegment(
                    senderAddress = sender,
                    receivedAtMillis = 1_700_000_000_000L,
                    bodyReader = { body },
                )
            },
        )

    private class RecordingHandler : SmsMessageHandler {
        val messages = mutableListOf<EligibleSmsMessage>()
        override suspend fun onEligibleMessage(message: EligibleSmsMessage) {
            messages += message
        }
    }
}