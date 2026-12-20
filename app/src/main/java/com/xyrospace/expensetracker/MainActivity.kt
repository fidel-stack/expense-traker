package com.xyrospace.expensetracker

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dagger.hilt.android.AndroidEntryPoint
import com.xyrospace.expensetracker.ui.navigation.ExpenseTrackerApp
import com.xyrospace.expensetracker.ui.theme.ExpenseTrackerTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    /** Set by a tapped category notification until its transaction has been opened. */
    private var transactionToOpen by mutableStateOf<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // A recreated activity, or one reopened from Recents, still holds its first intent.
        val isReopened = savedInstanceState != null ||
            intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (!isReopened) readTransactionToOpen(intent)
        setContent {
            ExpenseTrackerTheme {
                ExpenseTrackerApp(
                    transactionToOpen = transactionToOpen,
                    onTransactionOpened = { transactionToOpen = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readTransactionToOpen(intent)
    }

    private fun readTransactionToOpen(intent: Intent) {
        if (intent.hasExtra(EXTRA_TRANSACTION_ID)) {
            transactionToOpen = intent.getLongExtra(EXTRA_TRANSACTION_ID, 0L)
        }
    }

    companion object {
        private const val EXTRA_TRANSACTION_ID = "com.xyrospace.expensetracker.TRANSACTION_ID"

        /** Opens [transactionId] for editing, reusing the app's window when it is already open. */
        fun openTransactionIntent(context: Context, transactionId: Long): Intent =
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_TRANSACTION_ID, transactionId)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
    }
}
