package com.xyrospace.expensetracker.notifications

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.xyrospace.expensetracker.MainActivity
import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionEntity
import com.xyrospace.expensetracker.data.model.TransactionSource
import com.xyrospace.expensetracker.data.model.TransactionType
import com.xyrospace.expensetracker.data.repository.TransactionRepository
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Checks the notification itself and follows its tap target into the app. */
@HiltAndroidTest
class CategoryNotificationTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createEmptyComposeRule()

    @Inject
    lateinit var notifier: CategoryNotifier

    @Inject
    lateinit var repository: TransactionRepository

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val ids = mutableListOf<Long>()

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    @After
    fun tearDown() = runBlocking {
        ids.forEach {
            notifier.dismiss(it)
            repository.delete(it)
        }
    }

    private fun addTransaction(recipient: String): TransactionEntity = runBlocking {
        val transaction = TransactionEntity(
            amount = 50_000L,
            type = TransactionType.EXPENSE,
            category = "Uncategorized",
            recipient = recipient,
            date = 1_000L,
            source = TransactionSource.MPESA,
            needsReview = true,
            createdTimestamp = 1_000L,
            messageType = MessageTypes.PERSON_SEND,
        )
        val id = repository.insert(transaction)
        ids += id
        transaction.copy(id = id)
    }

    private fun shown(id: Long): Notification? =
        manager.activeNotifications.firstOrNull { it.id == id.toInt() }?.notification

    private fun waitUntil(condition: () -> Boolean) = composeRule.waitUntil(5_000, condition)

    private fun waitForEditorOf(recipient: String) = waitUntil {
        composeRule.onAllNodesWithTag("form_recipient").fetchSemanticsNodes().size == 1 &&
            runCatching {
                composeRule.onNodeWithTag("form_recipient").assert(hasText(recipient))
            }.isSuccess
    }

    @Test
    fun theNotificationNamesThePaymentAndHidesItOnALockedScreen() {
        val notification = notifier.notification(addTransaction("JOHN EXAMPLE"))

        val text = notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertTrue(text, text.contains("JOHN EXAMPLE"))
        assertEquals(Notification.VISIBILITY_PRIVATE, notification.visibility)
        val locked = notification.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT)
        assertFalse(locked.toString().contains("JOHN EXAMPLE"))
        assertEquals(context.packageName, notification.contentIntent.creatorPackage)
    }

    @Test
    fun withoutPermissionNothingIsShownAndNothingFails() {
        assumeTrue("Notifications are allowed here", !notifier.isEnabled())
        val transaction = addTransaction("JOHN EXAMPLE")

        notifier.ask(transaction)

        assertNull(shown(transaction.id))
    }

    /** Skipped unless the device already allows this app to post notifications. */
    @Test
    fun theNotificationIsShownUntilItIsWithdrawn() {
        assumeTrue("Notifications are not allowed here", notifier.isEnabled())
        val transaction = addTransaction("JOHN EXAMPLE")

        notifier.ask(transaction)
        waitUntil { shown(transaction.id) != null }

        notifier.dismiss(transaction.id)
        waitUntil { shown(transaction.id) == null }
    }

    @Test
    fun openingTheNotificationShowsItsTransactionInANewAndInAnOpenApp() {
        val first = addTransaction("FIRST EXAMPLE")
        val second = addTransaction("SECOND EXAMPLE")

        ActivityScenario.launch<MainActivity>(
            MainActivity.openTransactionIntent(context, first.id),
        ).use { scenario ->
            waitForEditorOf("FIRST EXAMPLE")
            scenario.onActivity {
                it.startActivity(MainActivity.openTransactionIntent(it, second.id))
            }
            waitForEditorOf("SECOND EXAMPLE")
        }
    }
}
