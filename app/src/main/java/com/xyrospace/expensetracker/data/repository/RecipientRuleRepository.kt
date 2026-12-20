package com.xyrospace.expensetracker.data.repository

import com.xyrospace.expensetracker.data.categorization.MerchantCategoryResolver.Companion.SELF_TRANSFER
import com.xyrospace.expensetracker.data.categorization.MerchantCategoryResolver.Companion.UNCATEGORIZED
import com.xyrospace.expensetracker.data.local.RecipientNameNormalizer
import com.xyrospace.expensetracker.data.local.RecipientRuleDao
import com.xyrospace.expensetracker.data.local.RecipientRuleEntity
import com.xyrospace.expensetracker.data.local.findMatching
import com.xyrospace.expensetracker.parser.bank.MerchantIdentity
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

enum class RecipientRuleResult { SAVED, DUPLICATE, INVALID_NAME }

@Singleton
class RecipientRuleRepository @Inject constructor(
    private val recipientRuleDao: RecipientRuleDao,
) {
    fun observeAll(): Flow<List<RecipientRuleEntity>> = recipientRuleDao.observeAll()

    suspend fun getAll(): List<RecipientRuleEntity> = recipientRuleDao.getAll()

    suspend fun findByRecipientName(name: String): RecipientRuleEntity? =
        recipientRuleDao.findByNormalizedRecipient(RecipientNameNormalizer.normalize(name))

    suspend fun insert(recipientName: String, category: String): Long =
        recipientRuleDao.insert(RecipientRuleEntity.create(recipientName = recipientName, category = category))

    suspend fun update(rule: RecipientRuleEntity): Int = recipientRuleDao.update(rule)

    /**
     * Creates a rule, or changes rule [id]. A name that another rule already covers is refused, so
     * one merchant can never have two competing categories.
     */
    suspend fun save(
        id: Long?,
        recipientName: String,
        category: String,
        isOwnAccount: Boolean = false,
    ): RecipientRuleResult {
        val name = recipientName.trim()
        if (name.length > MAX_NAME_LENGTH || MerchantIdentity.normalize(name).isEmpty()) {
            return RecipientRuleResult.INVALID_NAME
        }
        val covering = recipientRuleDao.findMatching(name)
        if (covering != null && covering.id != id) return RecipientRuleResult.DUPLICATE
        val rule = rule(id ?: 0L, name, category, isOwnAccount)
        if (id == null) recipientRuleDao.insert(rule) else update(rule)
        return RecipientRuleResult.SAVED
    }

    /**
     * `Self transfer` and "own account" always go together. Either one alone would count the
     * user's own money as spending, or leave a transfer without a category.
     */
    private fun rule(id: Long, name: String, category: String, isOwnAccount: Boolean) =
        RecipientRuleEntity.create(
            id = id,
            recipientName = name,
            category = if (isOwnAccount && category == UNCATEGORIZED) SELF_TRANSFER else category,
            isOwnAccount = isOwnAccount || category == SELF_TRANSFER,
        )

    /** The rule that already decides the category for [recipientName], if any. */
    suspend fun findMatching(recipientName: String): RecipientRuleEntity? =
        recipientRuleDao.findMatching(recipientName)

    /** Makes [category] the rule for [recipientName], replacing the one that already covers it. */
    suspend fun setCategory(recipientName: String, category: String) =
        replace(recipientName, category) { it?.isOwnAccount == true }

    /** Makes every later transaction with [recipientName] a transfer between the user's accounts. */
    suspend fun setOwnAccount(recipientName: String, category: String) =
        replace(recipientName, category) { true }

    private suspend fun replace(
        recipientName: String,
        category: String,
        isOwnAccount: (RecipientRuleEntity?) -> Boolean,
    ) {
        val covering = recipientRuleDao.findMatching(recipientName)
        val name = covering?.recipientName ?: recipientName
        val rule = rule(covering?.id ?: 0L, name, category, isOwnAccount(covering))
        if (covering == null) recipientRuleDao.insert(rule) else update(rule)
    }

    /** Undoes [setOwnAccount]. A rule left without a spending category decides nothing, so it goes. */
    suspend fun clearOwnAccount(recipientName: String, category: String) {
        val covering = recipientRuleDao.findMatching(recipientName) ?: return
        if (category == UNCATEGORIZED || category == SELF_TRANSFER) {
            delete(covering.id)
        } else {
            update(covering.copy(category = category, isOwnAccount = false))
        }
    }

    suspend fun delete(id: Long): Int = recipientRuleDao.deleteById(id)

    companion object {
        const val MAX_NAME_LENGTH = 100
    }
}
