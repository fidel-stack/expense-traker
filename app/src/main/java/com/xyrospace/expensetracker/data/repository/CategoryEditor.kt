package com.xyrospace.expensetracker.data.repository

import com.xyrospace.expensetracker.data.categorization.AutomaticCategories
import com.xyrospace.expensetracker.data.categorization.MerchantCategoryResolver.Companion.SELF_TRANSFER
import com.xyrospace.expensetracker.data.categorization.MerchantCategoryResolver.Companion.UNCATEGORIZED
import com.xyrospace.expensetracker.data.local.CategoryDao
import com.xyrospace.expensetracker.data.local.CategoryEntity
import com.xyrospace.expensetracker.data.local.CategoryUsage
import com.xyrospace.expensetracker.data.local.CategoryUsageDao
import com.xyrospace.expensetracker.data.local.TransactionRunner
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

enum class CategoryResult { DONE, INVALID_NAME, DUPLICATE, NOT_ALLOWED }

/** Adds, changes and removes categories without ever losing a transaction or a recipient rule. */
@Singleton
class CategoryEditor @Inject constructor(
    private val categoryDao: CategoryDao,
    private val usageDao: CategoryUsageDao,
    private val transactionRunner: TransactionRunner,
) {
    fun observeUsage(): Flow<List<CategoryUsage>> = usageDao.observeUsage()

    /** Adds a category when [id] is null, otherwise changes that category everywhere it is used. */
    suspend fun save(id: Long?, name: String, icon: String, color: String): CategoryResult {
        val cleanName = name.trim().replace(Regex("\\s+"), " ")
        if (cleanName.isEmpty() || cleanName.length > MAX_NAME_LENGTH) return CategoryResult.INVALID_NAME
        return transactionRunner.run {
            val sameName = categoryDao.getByName(cleanName)
            if (sameName != null && sameName.id != id) return@run CategoryResult.DUPLICATE
            if (id == null) {
                categoryDao.insert(CategoryEntity(name = cleanName, icon = icon, color = color))
                return@run CategoryResult.DONE
            }
            val current = categoryDao.getAll().firstOrNull { it.id == id }
                ?: return@run CategoryResult.NOT_ALLOWED
            if (current.name in AutomaticCategories && current.name != cleanName) {
                return@run CategoryResult.NOT_ALLOWED
            }
            categoryDao.update(current.copy(name = cleanName, icon = icon, color = color))
            if (current.name != cleanName) {
                // The foreign key renames these itself, except when only upper/lower case changed.
                usageDao.moveTransactions(current.name, cleanName)
                usageDao.moveRules(current.name, cleanName)
            }
            CategoryResult.DONE
        }
    }

    /** Files everything under [replacement] and then removes category [id], or changes nothing. */
    suspend fun delete(id: Long, replacement: String): CategoryResult = transactionRunner.run {
        val current = categoryDao.getAll().firstOrNull { it.id == id }
        val target = categoryDao.getByName(replacement)
        if (current == null || target == null || current.id == target.id ||
            current.name in AutomaticCategories || target.name == SELF_TRANSFER
        ) {
            return@run CategoryResult.NOT_ALLOWED
        }
        if (target.name == UNCATEGORIZED) usageDao.deleteSpendingRules(current.name)
        usageDao.moveTransactions(current.name, target.name)
        usageDao.moveRules(current.name, target.name)
        categoryDao.deleteById(id)
        CategoryResult.DONE
    }

    companion object {
        const val MAX_NAME_LENGTH = 40
    }
}
