package com.xyrospace.expensetracker.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xyrospace.expensetracker.data.categorization.AutomaticCategories
import com.xyrospace.expensetracker.data.categorization.MerchantCategoryResolver
import com.xyrospace.expensetracker.data.local.CategoryEntity
import com.xyrospace.expensetracker.data.repository.CategoryEditor
import com.xyrospace.expensetracker.data.repository.CategoryRepository
import com.xyrospace.expensetracker.data.repository.CategoryResult
import com.xyrospace.expensetracker.ui.components.categoryColorChoices
import com.xyrospace.expensetracker.ui.components.categoryIconChoices
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.CancellationException
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CategoryItem(val category: CategoryEntity, val transactions: Int) {
    /** The app files transactions here by name, so the name has to stay. */
    val isAutomatic: Boolean get() = category.name in AutomaticCategories
}

/** Adds a category when [id] is null, otherwise edits that one. */
data class CategoryDialogState(
    val id: Long? = null,
    val name: String = "",
    val icon: String = categoryIconChoices.first(),
    val color: String = categoryColorChoices.first(),
    val isAutomatic: Boolean = false,
    val errorMessage: String? = null,
)

data class CategoryRemovalState(
    val item: CategoryItem,
    val replacement: String = MerchantCategoryResolver.UNCATEGORIZED,
    val errorMessage: String? = null,
)

data class CategoriesUiState(
    val isLoading: Boolean = true,
    val items: List<CategoryItem> = emptyList(),
    val dialog: CategoryDialogState? = null,
    val removal: CategoryRemovalState? = null,
) {
    /** Where a removed category's transactions can go. `Self transfer` would change what they are. */
    val replacements: List<CategoryEntity>
        get() = items.map { it.category }.filter {
            it.id != removal?.item?.category?.id && it.name != MerchantCategoryResolver.SELF_TRANSFER
        }
}

@HiltViewModel
class CategoriesViewModel @Inject constructor(
    categoryRepository: CategoryRepository,
    private val editor: CategoryEditor,
) : ViewModel() {
    private val dialog = MutableStateFlow<CategoryDialogState?>(null)
    private val removal = MutableStateFlow<CategoryRemovalState?>(null)

    val uiState: StateFlow<CategoriesUiState> = combine(
        categoryRepository.observeAll(),
        editor.observeUsage(),
        dialog,
        removal,
    ) { categories, usage, dialog, removal ->
        val counts = usage.associate { it.category.lowercase() to it.transactions }
        CategoriesUiState(
            isLoading = false,
            items = categories.map { CategoryItem(it, counts[it.name.lowercase()] ?: 0) }
                .sortedBy { it.category.name.lowercase() },
            dialog = dialog,
            removal = removal,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CategoriesUiState())

    fun onAdd() {
        dialog.value = CategoryDialogState()
    }

    fun onEdit(item: CategoryItem) {
        dialog.value = CategoryDialogState(
            id = item.category.id,
            name = item.category.name,
            icon = item.category.icon,
            color = item.category.color,
            isAutomatic = item.isAutomatic,
        )
    }

    fun onDialogChange(change: CategoryDialogState) = dialog.update { it?.let { change.copy(errorMessage = null) } }

    fun dismissDialog() {
        dialog.value = null
    }

    fun confirmDialog() {
        val input = dialog.value ?: return
        viewModelScope.launch {
            val error = errorFrom { editor.save(input.id, input.name, input.icon, input.color) }
            dialog.update { if (error == null) null else it?.copy(errorMessage = error) }
        }
    }

    fun onRemove(item: CategoryItem) {
        removal.value = CategoryRemovalState(item)
    }

    fun onReplacementChange(name: String) = removal.update { it?.copy(replacement = name, errorMessage = null) }

    fun dismissRemoval() {
        removal.value = null
    }

    fun confirmRemoval() {
        val input = removal.value ?: return
        viewModelScope.launch {
            val error = errorFrom { editor.delete(input.item.category.id, input.replacement) }
            removal.update { if (error == null) null else it?.copy(errorMessage = error) }
        }
    }

    private suspend fun errorFrom(change: suspend () -> CategoryResult): String? = try {
        when (change()) {
            CategoryResult.DONE -> null
            CategoryResult.INVALID_NAME -> "Enter a name of 1–${CategoryEditor.MAX_NAME_LENGTH} characters."
            CategoryResult.DUPLICATE -> "There is already a category with this name."
            CategoryResult.NOT_ALLOWED -> "This category can't be changed like that."
        }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        "Couldn't save this change. Please try again."
    }
}
