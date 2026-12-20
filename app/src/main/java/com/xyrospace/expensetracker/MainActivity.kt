package com.xyrospace.expensetracker

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.xyrospace.expensetracker.security.AppLock
import com.xyrospace.expensetracker.security.AppLockRepository
import com.xyrospace.expensetracker.security.AppLockSettings
import com.xyrospace.expensetracker.security.LockState
import com.xyrospace.expensetracker.ui.lock.AppLockScreen
import com.xyrospace.expensetracker.ui.navigation.ExpenseTrackerApp
import com.xyrospace.expensetracker.ui.theme.ExpenseTrackerTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var appLock: AppLock

    @Inject
    lateinit var appLockRepository: AppLockRepository

    /** Set by a tapped category notification until its transaction has been opened. */
    private var transactionToOpen by mutableStateOf<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // A recreated activity, or one reopened from Recents, still holds its first intent.
        val isReopened = savedInstanceState != null ||
            intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (!isReopened) readTransactionToOpen(intent)
        // Still waiting behind the app lock when Android recreated this window.
        if (savedInstanceState?.containsKey(EXTRA_TRANSACTION_ID) == true) {
            transactionToOpen = savedInstanceState.getLong(EXTRA_TRANSACTION_ID)
        }
        setContent {
            ExpenseTrackerTheme {
                val lockState by appLock.state.collectAsState()
                val lockSettings by appLockRepository.settings.collectAsState(AppLockSettings())
                LaunchedEffect(lockSettings.isEnabled) { hideFromRecents(lockSettings.isEnabled) }
                // Nothing of the app exists while it is locked, not even an open dialog. The holder
                // keeps the open screen, so unlocking returns to it.
                val screens = rememberSaveableStateHolder()
                when (lockState) {
                    LockState.CHECKING -> Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                        content = {},
                    )
                    LockState.LOCKED -> AppLockScreen()
                    LockState.UNLOCKED -> screens.SaveableStateProvider("app") {
                        ExpenseTrackerApp(
                            transactionToOpen = transactionToOpen,
                            onTransactionOpened = { transactionToOpen = null },
                        )
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) appLock.lock()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        transactionToOpen?.let { outState.putLong(EXTRA_TRANSACTION_ID, it) }
    }

    /** Android keeps a picture of the app for Recents, which would show what the lock hides. */
    private fun hideFromRecents(hide: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setRecentsScreenshotEnabled(!hide)
        } else if (hide) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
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
