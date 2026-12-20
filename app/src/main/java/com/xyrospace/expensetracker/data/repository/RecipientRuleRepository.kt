package com.xyrospace.expensetracker.data.repository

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
    suspend fun save(id: Long?, recipientName: String, category: String): RecipientRuleResult {
        val name = recipientName.trim()
        if (name.length > MAX_NAME_LENGTH || MerchantIdentity.normalize(name).isEmpty()) {
            return RecipientRuleResult.INVALID_NAME
        }
        val covering = recipientRuleDao.findMatching(name)
        if (covering != null && covering.id != id) return RecipientRuleResult.DUPLICATE
        if (id == null) {
            insert(name, category)
        } else {
            update(RecipientRuleEntity.create(id = id, recipientName = name, category = category))
        }
        return RecipientRuleResult.SAVED
    }

    /** The rule that already decides the category for [recipientName], if any. */
    suspend fun findMatching(recipientName: String): RecipientRuleEntity? =
        recipientRuleDao.findMatching(recipientName)

    /** Makes [category] the rule for [recipientName], replacing the one that already covers it. */
    suspend fun setCategory(recipientName: String, category: String) {
        val covering = recipientRuleDao.findMatching(recipientName)
        if (covering == null) {
            insert(recipientName, category)
        } else {
            update(covering.copy(category = category))
        }
    }

    suspend fun delete(id: Long): Int = recipientRuleDao.deleteById(id)

    companion object {
        const val MAX_NAME_LENGTH = 100
    }
}
