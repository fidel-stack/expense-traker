package com.xyrospace.expensetracker.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel

class KeywordActions(
    val onBack: () -> Unit = {},
    val onAdd: () -> Unit = {},
    val onInputChange: (String) -> Unit = {},
    val onConfirm: () -> Unit = {},
    val onDismiss: () -> Unit = {},
    val onRemove: (String) -> Unit = {},
    val onRemoveConfirm: () -> Unit = {},
    val onRemoveDismiss: () -> Unit = {},
)

@Composable
fun SubscriptionKeywordsScreen(
    onNavigateBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    SubscriptionKeywordsContent(
        state = state,
        actions = KeywordActions(
            onBack = onNavigateBack,
            onAdd = viewModel::onAddKeywordClick,
            onInputChange = viewModel::onAddKeywordInputChange,
            onConfirm = viewModel::confirmAddKeyword,
            onDismiss = viewModel::dismissAddKeywordDialog,
            onRemove = viewModel::onRemoveKeywordClick,
            onRemoveConfirm = viewModel::confirmRemoveKeyword,
            onRemoveDismiss = viewModel::dismissRemoveKeywordDialog,
        ),
    )
}

@Composable
fun SubscriptionKeywordsContent(state: SettingsUiState, actions: KeywordActions) {
    SettingsListPage(
        title = "Subscription keywords",
        description = "A card or bank payment to a merchant whose name contains one of these keywords " +
            "is categorised as Subscriptions. Recipient rules take priority, and changes only apply " +
            "to transactions received afterwards.",
        onBack = actions.onBack,
        tag = "keywords",
        isLoading = state.isLoading,
        errorMessage = state.errorMessage,
    ) {
        item { AddButton("Add keyword", actions.onAdd, tag = "add_keyword_button") }
        if (state.subscriptionKeywords.isEmpty()) {
            item { EmptyKeywordCard() }
        }
        items(state.subscriptionKeywords, key = { it }) { keyword ->
            KeywordRow(keyword = keyword, onRemove = { actions.onRemove(keyword) })
        }
    }

    state.addKeywordDialog?.let { dialog ->
        AddKeywordDialog(
            dialog = dialog,
            onInputChange = actions.onInputChange,
            onConfirm = actions.onConfirm,
            onDismiss = actions.onDismiss,
        )
    }
    state.keywordPendingRemoval?.let { keyword ->
        RemoveKeywordDialog(
            keyword = keyword,
            onConfirm = actions.onRemoveConfirm,
            onDismiss = actions.onRemoveDismiss,
        )
    }
}

@Composable
private fun EmptyKeywordCard() {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        Text(
            text = "No subscription keywords are configured. Merchant payments will only be " +
                "categorised by recipient rules or recurrence detection.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(16.dp),
        )
    }
}

@Composable
private fun KeywordRow(keyword: String, onRemove: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = keyword,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f).testTag("keyword_$keyword"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        IconButton(
            onClick = onRemove,
            modifier = Modifier.testTag("remove_keyword_$keyword"),
        ) {
            Icon(
                imageVector = Icons.Filled.Delete,
                contentDescription = "Remove $keyword",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AddKeywordDialog(
    dialog: AddKeywordDialogState,
    onInputChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add subscription keyword") },
        text = {
            Column {
                Text(
                    text = "Payments to a merchant whose name contains this keyword will be " +
                        "categorised as Subscriptions. Matching ignores case.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = dialog.input,
                    onValueChange = onInputChange,
                    singleLine = true,
                    label = { Text("Keyword") },
                    isError = dialog.errorMessage != null,
                    supportingText = dialog.errorMessage?.let { message -> { Text(message) } },
                    modifier = Modifier.fillMaxWidth().testTag("keyword_input"),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("confirm_add_keyword")) {
                Text("Add")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun RemoveKeywordDialog(
    keyword: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Remove keyword?") },
        text = { Text("Remove \"$keyword\" from subscription keywords?") },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("confirm_remove_keyword")) {
                Text("Remove", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
