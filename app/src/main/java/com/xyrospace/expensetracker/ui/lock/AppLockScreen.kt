package com.xyrospace.expensetracker.ui.lock

import android.app.Activity
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.xyrospace.expensetracker.security.showBiometricPrompt

@Composable
fun AppLockScreen(viewModel: AppLockViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsState()
    val activity = LocalActivityResultRegistryOwner.current as? Activity
    val recoveryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) viewModel.onRecovered()
    }

    val prompt = remember { mutableStateOf<CancellationSignal?>(null) }
    val askForFingerprint = {
        if (activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            prompt.value?.cancel()
            prompt.value = showBiometricPrompt(activity, viewModel::onBiometricSuccess)
        }
    }
    // Asks by itself once each time the app is opened, and never again after "Use PIN".
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, state.useBiometrics) {
        var isAsked = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> if (state.useBiometrics && !isAsked) {
                    isAsked = true
                    askForFingerprint()
                }
                Lifecycle.Event.ON_STOP -> {
                    prompt.value?.cancel()
                    isAsked = false
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            prompt.value?.cancel()
        }
    }

    AppLockContent(
        state = state,
        onPinChange = viewModel::onPinChange,
        onUnlock = viewModel::unlockWithPin,
        onUseFingerprint = askForFingerprint,
        onForgotPin = { viewModel.recoveryIntent()?.let(recoveryLauncher::launch) },
    )
}

@Composable
fun AppLockContent(
    state: AppLockUiState,
    onPinChange: (String) -> Unit,
    onUnlock: () -> Unit,
    onUseFingerprint: () -> Unit,
    onForgotPin: () -> Unit,
) {
    Surface(Modifier.fillMaxSize().testTag("screen_lock"), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(40.dp),
            )
            Spacer(Modifier.height(12.dp))
            Text("Expense Tracker is locked", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(20.dp))
            OutlinedTextField(
                value = state.pin,
                onValueChange = onPinChange,
                label = { Text("PIN") },
                singleLine = true,
                enabled = !state.isChecking,
                isError = state.errorMessage != null,
                supportingText = state.errorMessage?.let { { Text(it, Modifier.testTag("lock_error")) } },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { onUnlock() }),
                modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth().testTag("lock_pin"),
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onUnlock,
                enabled = state.pin.isNotEmpty() && !state.isChecking,
                modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth().testTag("lock_unlock"),
            ) { Text("Unlock") }
            if (state.useBiometrics) {
                TextButton(onClick = onUseFingerprint, modifier = Modifier.testTag("lock_fingerprint")) {
                    Text("Use fingerprint")
                }
            }
            if (state.canRecover) {
                TextButton(onClick = onForgotPin, modifier = Modifier.testTag("lock_forgot")) {
                    Text("Forgot PIN?")
                }
            }
        }
    }
}
