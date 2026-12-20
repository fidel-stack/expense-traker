package com.xyrospace.expensetracker.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.xyrospace.expensetracker.sms.AllowedSender

class SenderActions(
    val onBack: () -> Unit = {},
    val onAdd: () -> Unit = {},
    val onInputChange: (String) -> Unit = {},
    val onConfirm: () -> Unit = {},
    val onDismiss: () -> Unit = {},
    val onRemove: (AllowedSender) -> Unit = {},
    val onRemoveConfirm: () -> Unit = {},
    val onRemoveDismiss: () -> Unit = {},
)

@Composable
fun SmsSendersScreen(
    onNavigateBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    SmsSendersContent(
        state = state,
        actions = SenderActions(
            onBack = onNavigateBack,
            onAdd = viewModel::onAddSenderClick,
            onInputChange = viewModel::onAddSenderInputChange,
            onConfirm = viewModel::confirmAddSender,
            onDismiss = viewModel::dismissAddSenderDialog,
            onRemove = viewModel::onRemoveSenderClick,
            onRemoveConfirm = viewModel::confirmRemoveSender,
            onRemoveDismiss = viewModel::dismissRemoveSenderDialog,
        ),
    )
}

@Composable
fun SmsSendersContent(state: SettingsUiState, actions: SenderActions) {
    SettingsListPage(
        title = "Allowed senders",
        description = "Only messages from these institutions are processed. Everyone else's are ignored.",
        onBack = actions.onBack,
        tag = "senders",
        isLoading = state.isLoading,
        errorMessage = state.errorMessage,
    ) {
        item { AddButton("Add sender", actions.onAdd, tag = "add_sender_button") }
        if (state.allowedSenders.isEmpty()) {
            item { EmptyAllowlistCard() }
        }
        items(state.allowedSenders, key = { it.senderId }) { sender ->
            SenderRow(sender = sender, onRemove = { actions.onRemove(sender) })
        }
    }

    state.addSenderDialog?.let { dialog ->
        AddSenderDialog(
            dialog = dialog,
            onInputChange = actions.onInputChange,
            onConfirm = actions.onConfirm,
            onDismiss = actions.onDismiss,
        )
    }
    state.senderPendingRemoval?.let { sender ->
        RemoveSenderDialog(
            sender = sender,
            onConfirm = actions.onRemoveConfirm,
            onDismiss = actions.onRemoveDismiss,
        )
    }
}

@Composable
private fun EmptyAllowlistCard() {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        Text(
            text = "No senders are allowed. Messages from every sender will be ignored until you " +
                "add one.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(16.dp),
        )
    }
}

@Composable
private fun SenderRow(sender: AllowedSender, onRemove: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = senderIcon(sender.senderId),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = sender.displayName,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (sender.displayName != sender.senderId) {
                Text(
                    text = sender.senderId,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("sender_id_${sender.senderId}"),
                )
            }
        }
        IconButton(
            onClick = onRemove,
            modifier = Modifier.testTag("remove_sender_${sender.senderId}"),
        ) {
            Icon(
                imageVector = Icons.Filled.Delete,
                contentDescription = "Remove ${sender.displayName}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AddSenderDialog(
    dialog: AddSenderDialogState,
    onInputChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val error = dialog.errorMessage
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("add_sender_dialog"),
        title = { Text("Add sender") },
        text = {
            Column {
                Text(
                    text = "Enter the exact sender ID shown on messages from this institution.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = dialog.input,
                    onValueChange = onInputChange,
                    singleLine = true,
                    isError = error != null,
                    label = { Text("Sender ID") },
                    placeholder = { Text("e.g. MPESA") },
                    supportingText = error?.let { message -> { Text(message) } },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("add_sender_input"),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.testTag("add_sender_confirm"),
            ) {
                Text("Add")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun RemoveSenderDialog(
    sender: AllowedSender,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("remove_sender_dialog"),
        title = { Text("Remove ${sender.displayName}?") },
        text = {
            Text(
                "Future messages from ${sender.displayName} will be ignored. Transactions you " +
                    "have already saved are not affected.",
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.testTag("remove_sender_confirm"),
            ) {
                Text("Remove")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

private fun senderIcon(senderId: String): ImageVector =
    if (senderId == "MPESA" || senderId == "EQUITEL") Icons.Filled.Sms else Icons.Filled.AccountBalance
