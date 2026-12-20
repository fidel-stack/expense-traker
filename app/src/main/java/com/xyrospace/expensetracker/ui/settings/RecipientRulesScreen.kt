package com.xyrospace.expensetracker.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.xyrospace.expensetracker.data.categorization.MerchantCategoryResolver
import com.xyrospace.expensetracker.data.local.CategoryEntity
import com.xyrospace.expensetracker.data.local.RecipientRuleEntity
import com.xyrospace.expensetracker.ui.components.CategoryAvatar

/** Everything the recipient-rule page can ask for. */
class RuleActions(
    val onBack: () -> Unit = {},
    val onAdd: () -> Unit = {},
    val onEdit: (RecipientRuleEntity) -> Unit = {},
    val onNameChange: (String) -> Unit = {},
    val onCategoryChange: (String) -> Unit = {},
    val onOwnAccountChange: (Boolean) -> Unit = {},
    val onConfirm: () -> Unit = {},
    val onDismiss: () -> Unit = {},
    val onRemove: (RecipientRuleEntity) -> Unit = {},
    val onRemoveConfirm: () -> Unit = {},
    val onRemoveDismiss: () -> Unit = {},
)

@Composable
fun RecipientRulesScreen(
    onNavigateBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    RecipientRulesContent(
        state = state,
        actions = RuleActions(
            onBack = onNavigateBack,
            onAdd = viewModel::onAddRuleClick,
            onEdit = viewModel::onEditRuleClick,
            onNameChange = viewModel::onRuleNameChange,
            onCategoryChange = viewModel::onRuleCategoryChange,
            onOwnAccountChange = viewModel::onRuleOwnAccountChange,
            onConfirm = viewModel::confirmRule,
            onDismiss = viewModel::dismissRuleDialog,
            onRemove = viewModel::onRemoveRuleClick,
            onRemoveConfirm = viewModel::confirmRemoveRule,
            onRemoveDismiss = viewModel::dismissRemoveRuleDialog,
        ),
    )
}

@Composable
fun RecipientRulesContent(state: SettingsUiState, actions: RuleActions) {
    SettingsListPage(
        title = "Recipient rules",
        description = "New payments to these recipients always get the category you chose, ahead of " +
            "keywords and recurring payments. Your own accounts are recorded as transfers. You can " +
            "also save a rule while editing a transaction.",
        onBack = actions.onBack,
        tag = "rules",
        isLoading = state.isLoading,
        errorMessage = state.errorMessage,
    ) {
        item { AddButton("Add rule", actions.onAdd, tag = "add_rule_button") }
        items(state.recipientRules, key = { it.id }) { rule ->
            RuleRow(
                rule = rule,
                onEdit = { actions.onEdit(rule) },
                onRemove = { actions.onRemove(rule) },
            )
        }
    }

    state.ruleDialog?.let { dialog ->
        RuleDialog(dialog = dialog, categories = state.ruleCategories, actions = actions)
    }
    state.rulePendingRemoval?.let { rule ->
        RemoveRuleDialog(
            rule = rule,
            onConfirm = actions.onRemoveConfirm,
            onDismiss = actions.onRemoveDismiss,
        )
    }
}

private fun ruleSummary(rule: RecipientRuleEntity): String = when {
    !rule.isOwnAccount -> rule.category
    rule.category == MerchantCategoryResolver.SELF_TRANSFER -> "My own account"
    else -> "My own account · ${rule.category}"
}

@Composable
private fun RuleRow(rule: RecipientRuleEntity, onEdit: () -> Unit, onRemove: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .clickable(onClickLabel = "Edit rule", onClick = onEdit)
                .testTag("rule_${rule.id}"),
        ) {
            Text(
                text = rule.recipientName,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = ruleSummary(rule),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onRemove, modifier = Modifier.testTag("remove_rule_${rule.id}")) {
            Icon(
                imageVector = Icons.Filled.Delete,
                contentDescription = "Remove rule for ${rule.recipientName}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RuleDialog(
    dialog: RuleDialogState,
    categories: List<CategoryEntity>,
    actions: RuleActions,
) {
    var showCategories by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = actions.onDismiss,
        modifier = Modifier.testTag("rule_dialog"),
        title = { Text(if (dialog.ruleId == null) "Add recipient rule" else "Edit recipient rule") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = "Enter the name as it appears on the transaction. Upper case and " +
                        "punctuation don't matter.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = dialog.recipientName,
                    onValueChange = actions.onNameChange,
                    singleLine = true,
                    label = { Text("Recipient") },
                    modifier = Modifier.fillMaxWidth().testTag("rule_name"),
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = dialog.isOwnAccount,
                            role = Role.Checkbox,
                            onValueChange = actions.onOwnAccountChange,
                        )
                        .testTag("rule_own_account"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = dialog.isOwnAccount,
                        onCheckedChange = null,
                        modifier = Modifier.padding(end = 12.dp, top = 8.dp, bottom = 8.dp),
                    )
                    Column {
                        Text("This is my own account")
                        Text(
                            text = "New transactions become transfers and stay out of your totals.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Box {
                    OutlinedButton(
                        onClick = { showCategories = true },
                        modifier = Modifier.fillMaxWidth().testTag("rule_category"),
                    ) {
                        Text(
                            text = dialog.category ?: "Choose a category",
                            modifier = Modifier.weight(1f),
                        )
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                    }
                    DropdownMenu(
                        expanded = showCategories,
                        onDismissRequest = { showCategories = false },
                    ) {
                        categories.forEach { category ->
                            DropdownMenuItem(
                                text = { Text(category.name) },
                                onClick = {
                                    showCategories = false
                                    actions.onCategoryChange(category.name)
                                },
                                leadingIcon = { CategoryAvatar(category = category, size = 24.dp) },
                            )
                        }
                    }
                }
                dialog.errorMessage?.let { message ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = actions.onConfirm, modifier = Modifier.testTag("confirm_rule")) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun RemoveRuleDialog(
    rule: RecipientRuleEntity,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Remove rule?") },
        text = {
            Text(
                if (rule.isOwnAccount) {
                    "New transactions with ${rule.recipientName} will count as spending or income " +
                        "again. Saved transactions are not affected."
                } else {
                    "New payments to ${rule.recipientName} will no longer be filed under " +
                        "${rule.category}. Saved transactions are not affected."
                },
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("confirm_remove_rule")) {
                Text("Remove", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
