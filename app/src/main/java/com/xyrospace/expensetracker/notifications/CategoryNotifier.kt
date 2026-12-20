package com.xyrospace.expensetracker.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.xyrospace.expensetracker.MainActivity
import com.xyrospace.expensetracker.R
import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionEntity
import com.xyrospace.expensetracker.data.model.TransactionType
import com.xyrospace.expensetracker.ui.home.formatMoney
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Asks the user to categorise a transaction the app could not categorise itself. */
interface CategoryPrompt {
    fun ask(transaction: TransactionEntity)

    /** Withdraws the question once the transaction was edited or deleted. */
    fun dismiss(transactionId: Long)
}

/**
 * Shows the question as a local notification. Nothing is sent anywhere, and the amount and name
 * are left out of the version Android shows on a lock screen that hides sensitive content.
 */
@Singleton
class CategoryNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
) : CategoryPrompt {
    private val manager = NotificationManagerCompat.from(context)

    /** Android's answer, covering the permission, the app switch and the channel switch. */
    fun isEnabled(): Boolean = manager.areNotificationsEnabled() &&
        manager.getNotificationChannelCompat(CHANNEL_ID)?.importance !=
        NotificationManagerCompat.IMPORTANCE_NONE

    /** True when Android 13 or later still has to ask the user for permission. */
    fun needsPermission(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED

    fun settingsIntent(): Intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    @SuppressLint("MissingPermission") // isEnabled() includes the permission.
    override fun ask(transaction: TransactionEntity) {
        if (!isEnabled()) return
        createChannel()
        manager.notify(TAG, notificationId(transaction.id), notification(transaction))
    }

    override fun dismiss(transactionId: Long) = manager.cancel(TAG, notificationId(transactionId))

    internal fun notification(transaction: TransactionEntity): Notification = builder()
        .setContentText(categoryQuestion(transaction))
        .setStyle(NotificationCompat.BigTextStyle().bigText(categoryQuestion(transaction)))
        .setContentIntent(
            PendingIntent.getActivity(
                context,
                notificationId(transaction.id),
                MainActivity.openTransactionIntent(context, transaction.id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        .setAutoCancel(true)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setPublicVersion(builder().setContentText("A new transaction has no category.").build())
        .build()

    private fun builder() = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle("Choose a category")
        .setCategory(NotificationCompat.CATEGORY_REMINDER)

    private fun createChannel() = manager.createNotificationChannel(
        NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
            .setName("Category reminders")
            .setDescription("Asks for a category when a new transaction has none.")
            .build(),
    )

    private fun notificationId(transactionId: Long): Int = transactionId.toInt()

    private companion object {
        const val CHANNEL_ID = "category_reminders"
        const val TAG = "category"
    }
}

/** `KES 500.00 to JOHN DOE. Tap to choose a category.` */
fun categoryQuestion(transaction: TransactionEntity): String {
    // A fee-only record has no amount of its own.
    val amount = transaction.amount.takeIf { it > 0L } ?: transaction.feeAmountCents
    val money = formatMoney(amount, transaction.currency)
    // Money from the user's own bank is a transfer, but it was still received.
    val isIncoming = transaction.type == TransactionType.INCOME ||
        transaction.messageType == MessageTypes.MONEY_RECEIVED
    val direction = if (isIncoming) "from" else "to"
    val name = transaction.recipient?.takeIf { it.isNotBlank() }
    val summary = if (name == null) money else "$money $direction $name"
    return "$summary. Tap to choose a category."
}
