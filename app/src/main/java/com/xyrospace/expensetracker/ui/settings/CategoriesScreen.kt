package com.xyrospace.expensetracker.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.xyrospace.expensetracker.data.local.CategoryEntity
import com.xyrospace.expensetracker.ui.components.CategoryAvatar
import com.xyrospace.expensetracker.ui.components.categoryColorChoices
import com.xyrospace.expensetracker.ui.components.categoryIconChoices
import com.xyrospace.expensetracker.ui.components.categoryIconFor
import com.xyrospace.expensetracker.ui.components.parseCategoryColor
import com.xyrospace.expensetracker.ui.navigation.LocalBottomBarSpace

/** Everything the category manager can ask for. */
class CategoryActions(
    val onBack: () -> Unit = {},
    val onAdd: () -> Unit = {},
    val onEdit: (CategoryItem) -> Unit = {},
    val onDialogChange: (CategoryDialogState) -> Unit = {},
    val onDialogConfirm: () -> Unit = {},
    val onDialogDismiss: () -> Unit = {},
    val onRemove: (CategoryItem) -> Unit = {},
    val onReplacementChange: (String) -> Unit = {},
    val onRemovalConfirm: () -> Unit = {},
    val onRemovalDismiss: () -> Unit = {},
)

@Composable
fun CategoriesScreen(
    onNavigateBack: () -> Unit,
    viewModel: CategoriesViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    CategoriesContent(
        state = state,
        actions = CategoryActions(
            onBack = onNavigateBack,
            onAdd = viewModel::onAdd,
            onEdit = viewModel::onEdit,
            onDialogChange = viewModel::onDialogChange,
            onDialogConfirm = viewModel::confirmDialog,
            onDialogDismiss = viewModel::dismissDialog,
            onRemove = viewModel::onRemove,
            onReplacementChange = viewModel::onReplacementChange,
            onRemovalConfirm = viewModel::confirmRemoval,
            onRemovalDismiss = viewModel::dismissRemoval,
        ),
    )
}

@Composable
fun CategoriesContent(state: CategoriesUiState, actions: CategoryActions) {
    Column(Modifier.fillMaxSize().testTag("screen_categories")) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = actions.onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text(
                text = "Categories",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (state.isLoading) {
            CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            return@Column
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("categories_list"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp + LocalBottomBarSpace.current),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item {
                OutlinedButton(
                    onClick = actions.onAdd,
                    modifier = Modifier.fillMaxWidth().testTag("add_category"),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Add category")
                }
            }
            item {
                Text(
                    text = "Tap a category to change it. Categories marked Automatic are filled in by " +
                        "the app, so they keep their name and can't be removed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            items(state.items, key = { it.category.id }) { item -> CategoryRow(item, actions) }
        }
    }
    state.dialog?.let { CategoryDialog(it, actions) }
    state.removal?.let { RemovalDialog(it, state.replacements, actions) }
}

private fun transactionCount(count: Int): String =
    if (count == 1) "1 transaction" else "$count transactions"

@Composable
private fun CategoryRow(item: CategoryItem, actions: CategoryActions) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "Edit category") { actions.onEdit(item) }
            .padding(vertical = 6.dp)
            .testTag("category_${item.category.name}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CategoryAvatar(category = item.category)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = item.category.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = transactionCount(item.transactions) + if (item.isAutomatic) " · Automatic" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (item.isAutomatic) {
            Spacer(Modifier.size(48.dp))
        } else {
            IconButton(
                onClick = { actions.onRemove(item) },
                modifier = Modifier.testTag("remove_category_${item.category.name}"),
            ) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = "Remove ${item.category.name}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryDialog(dialog: CategoryDialogState, actions: CategoryActions) {
    val color = parseCategoryColor(dialog.color)
    AlertDialog(
        onDismissRequest = actions.onDialogDismiss,
        modifier = Modifier.testTag("category_dialog"),
        title = { Text(if (dialog.id == null) "Add category" else "Edit category") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = dialog.name,
                    onValueChange = { actions.onDialogChange(dialog.copy(name = it)) },
                    label = { Text("Name") },
                    singleLine = true,
                    enabled = !dialog.isAutomatic,
                    supportingText = if (dialog.isAutomatic) {
                        { Text("The app uses this name, so it can't be changed.") }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth().testTag("category_name"),
                )
                Spacer(Modifier.height(12.dp))
                Text("Color", style = MaterialTheme.typography.labelLarge)
                FlowRow {
                    // A color from an older version stays available while editing.
                    (listOf(dialog.color) + categoryColorChoices).distinct().sorted().forEach { choice ->
                        val isSelected = choice == dialog.color
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .selectable(selected = isSelected) {
                                    actions.onDialogChange(dialog.copy(color = choice))
                                }
                                .semantics { contentDescription = "Color $choice" }
                                .testTag("color_$choice")
                                .padding(6.dp)
                                .clip(CircleShape)
                                .background(parseCategoryColor(choice)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isSelected) {
                                Icon(Icons.Filled.Check, contentDescription = null, tint = Color.White)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("Icon", style = MaterialTheme.typography.labelLarge)
                FlowRow {
                    (listOf(dialog.icon) + categoryIconChoices).distinct().sorted().forEach { choice ->
                        val isSelected = choice == dialog.icon
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .selectable(selected = isSelected) {
                                    actions.onDialogChange(dialog.copy(icon = choice))
                                }
                                .testTag("icon_$choice")
                                .padding(3.dp)
                                .clip(CircleShape)
                                .background(if (isSelected) color.copy(alpha = 0.16f) else Color.Transparent)
                                .border(2.dp, if (isSelected) color else Color.Transparent, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = categoryIconFor(choice),
                                contentDescription = choice.replace('_', ' '),
                                tint = if (isSelected) color else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
                ErrorText(dialog.errorMessage)
            }
        },
        confirmButton = {
            TextButton(onClick = actions.onDialogConfirm, modifier = Modifier.testTag("confirm_category")) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onDialogDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun RemovalDialog(
    removal: CategoryRemovalState,
    replacements: List<CategoryEntity>,
    actions: CategoryActions,
) {
    var showReplacements by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = actions.onRemovalDismiss,
        modifier = Modifier.testTag("remove_category_dialog"),
        title = { Text("Remove ${removal.item.category.name}?") },
        text = {
            Column {
                Text(
                    text = "It has ${transactionCount(removal.item.transactions)}. Nothing is deleted: " +
                        "transactions and recipient rules move to the category you choose here.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                Box {
                    OutlinedButton(
                        onClick = { showReplacements = true },
                        modifier = Modifier.fillMaxWidth().testTag("replacement_category"),
                    ) {
                        Text(removal.replacement, modifier = Modifier.weight(1f))
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = "Choose another category")
                    }
                    DropdownMenu(expanded = showReplacements, onDismissRequest = { showReplacements = false }) {
                        replacements.forEach { category ->
                            DropdownMenuItem(
                                text = { Text(category.name) },
                                onClick = {
                                    showReplacements = false
                                    actions.onReplacementChange(category.name)
                                },
                                leadingIcon = { CategoryAvatar(category = category, size = 24.dp) },
                            )
                        }
                    }
                }
                ErrorText(removal.errorMessage)
            }
        },
        confirmButton = {
            TextButton(
                onClick = actions.onRemovalConfirm,
                modifier = Modifier.testTag("confirm_remove_category"),
            ) { Text("Remove") }
        },
        dismissButton = {
            TextButton(onClick = actions.onRemovalDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun ErrorText(message: String?) {
    if (message == null) return
    Spacer(Modifier.height(8.dp))
    Text(
        text = message,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
    )
}
