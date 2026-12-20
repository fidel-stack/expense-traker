package com.xyrospace.expensetracker.data

import com.xyrospace.expensetracker.data.local.RecipientRuleDao
import com.xyrospace.expensetracker.data.local.RecipientRuleEntity
import com.xyrospace.expensetracker.data.local.findMatching
import com.xyrospace.expensetracker.data.repository.RecipientRuleRepository
import com.xyrospace.expensetracker.data.repository.RecipientRuleResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecipientRuleRepositoryTest {
    private val dao = InMemoryRuleDao()
    private val repository = RecipientRuleRepository(dao)

    private fun rules() = dao.rules.map { it.recipientName to it.category }

    @Test
    fun aRuleIsAddedOnceAndAnEquivalentNameIsRefused() = runBlocking {
        assertEquals(RecipientRuleResult.SAVED, repository.save(null, "  Netflix.com ", "Subscriptions"))
        assertEquals(RecipientRuleResult.DUPLICATE, repository.save(null, "NETFLIX COM", "Food"))

        assertEquals(listOf("Netflix.com" to "Subscriptions"), rules())
    }

    @Test
    fun aRuleCanBeRenamedButNotOntoAnotherRule() = runBlocking {
        repository.save(null, "Naivas", "Food")
        repository.save(null, "Uber", "Transport")
        val uber = dao.rules.single { it.recipientName == "Uber" }.id

        assertEquals(RecipientRuleResult.SAVED, repository.save(uber, "UBER", "Travel"))
        assertEquals(RecipientRuleResult.DUPLICATE, repository.save(uber, "naivas", "Travel"))

        assertEquals(listOf("Naivas" to "Food", "UBER" to "Travel"), rules())
    }

    @Test
    fun namesWithoutLettersOrDigitsAndOverlongNamesAreRefused() = runBlocking {
        listOf("", "   ", "***", "x".repeat(RecipientRuleRepository.MAX_NAME_LENGTH + 1)).forEach {
            assertEquals(RecipientRuleResult.INVALID_NAME, repository.save(null, it, "Food"))
        }
        assertEquals(emptyList<Any>(), rules())
    }

    @Test
    fun settingACategoryReplacesTheRuleThatAlreadyCoversTheName() = runBlocking {
        repository.setCategory("Netflix.com", "Food")
        repository.setCategory("NETFLIX COM", "Subscriptions")

        assertEquals(listOf("Netflix.com" to "Subscriptions"), rules())
    }

    @Test
    fun anOwnAccountReplacesTheRuleForTheNameAndKeepsItsFlagWhenTheCategoryChanges() = runBlocking {
        repository.setCategory("John Doe 0712", "Food")
        repository.setOwnAccount("JOHN DOE 0712", "Bank transfer")
        repository.setCategory("JOHN DOE 0712", "Other")

        val rule = dao.rules.single()
        assertEquals("Other", rule.category)
        assertEquals(true, rule.isOwnAccount)
    }

    @Test
    fun selfTransferAndOwnAccountAlwaysGoTogether() = runBlocking {
        repository.setOwnAccount("First", "Uncategorized")
        repository.setCategory("Second", "Self transfer")
        repository.save(null, "Third", "Self transfer")
        repository.save(null, "Fourth", "Uncategorized", isOwnAccount = true)

        assertEquals(4, dao.rules.size)
        assertEquals(setOf("Self transfer"), dao.rules.map { it.category }.toSet())
        assertEquals(setOf(true), dao.rules.map { it.isOwnAccount }.toSet())

        repository.clearOwnAccount("First", "Self transfer")
        assertEquals(3, dao.rules.size)
    }

    @Test
    fun clearingAnOwnAccountKeepsOnlyARuleThatStillDecidesSomething() = runBlocking {
        repository.setOwnAccount("First", "Uncategorized")
        repository.setOwnAccount("Second", "Uncategorized")
        repository.clearOwnAccount("First", "Uncategorized")
        repository.clearOwnAccount("Second", "Food")
        repository.clearOwnAccount("Unknown", "Food")

        val rule = dao.rules.single()
        assertEquals("Second" to "Food", rule.recipientName to rule.category)
        assertEquals(false, rule.isOwnAccount)
    }

    @Test
    fun theExactNameWinsAndUnrelatedNamesNeverMatch() = runBlocking {
        dao.insert(RecipientRuleEntity.create(recipientName = "A-B", category = "Food"))
        dao.insert(RecipientRuleEntity.create(recipientName = "A B", category = "Travel"))

        assertEquals("Travel", dao.findMatching("a b")?.category)
        assertNull(dao.findMatching("A B C"))
        assertNull(dao.findMatching("***"))
        assertNull(dao.findMatching(""))
    }
}

private class InMemoryRuleDao : RecipientRuleDao {
    val rules = mutableListOf<RecipientRuleEntity>()

    override suspend fun insert(rule: RecipientRuleEntity): Long {
        val id = (rules.maxOfOrNull { it.id } ?: 0L) + 1L
        rules += rule.copy(id = id)
        return id
    }

    override suspend fun update(rule: RecipientRuleEntity): Int {
        val index = rules.indexOfFirst { it.id == rule.id }
        if (index < 0) return 0
        rules[index] = rule
        return 1
    }

    override suspend fun deleteById(id: Long): Int = if (rules.removeAll { it.id == id }) 1 else 0

    override fun observeAll(): Flow<List<RecipientRuleEntity>> = flowOf(rules.toList())

    override suspend fun getAll(): List<RecipientRuleEntity> = rules.toList()

    override suspend fun findByNormalizedRecipient(normalizedName: String): RecipientRuleEntity? =
        rules.firstOrNull { it.normalizedRecipient == normalizedName }
}
