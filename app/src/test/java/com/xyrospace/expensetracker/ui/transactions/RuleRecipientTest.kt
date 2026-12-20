package com.xyrospace.expensetracker.ui.transactions

import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionEntity
import com.xyrospace.expensetracker.data.model.TransactionSource
import com.xyrospace.expensetracker.data.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which transactions can offer "Always use this category", and for which name. */
class RuleRecipientTest {
    private fun transaction(
        messageType: String,
        recipient: String?,
        merchantKey: String = "",
    ) = TransactionEntity(
        amount = 1_000L,
        type = TransactionType.EXPENSE,
        category = "Uncategorized",
        recipient = recipient,
        date = 0L,
        source = TransactionSource.BANK,
        createdTimestamp = 0L,
        messageType = messageType,
        merchantKey = merchantKey,
    )

    @Test
    fun theNameFromTheMessageIsUsed() {
        assertEquals(
            "EXAMPLE* CLOUD",
            ruleRecipientFor(transaction(MessageTypes.CARD_PAYMENT, "EXAMPLE* CLOUD", "EXAMPLE CLOUD")),
        )
        assertEquals("JOHN DOE", ruleRecipientFor(transaction(MessageTypes.PERSON_SEND, "JOHN DOE")))
    }

    @Test
    fun aNicknameGivenByTheUserIsNotUsedBecauseTheNextMessageWillNotCarryIt() {
        val renamed = transaction(MessageTypes.CARD_PAYMENT, "My cloud", "EXAMPLE CLOUD")
        assertEquals("EXAMPLE CLOUD", ruleRecipientFor(renamed))

        // Typing in the form does not change it either.
        val form = TransactionFormState(
            existing = transaction(MessageTypes.PERSON_SEND, "JOHN DOE"),
            recipient = "Johnny",
            category = "Food",
        )
        assertEquals("JOHN DOE", form.ruleRecipient)
    }

    @Test
    fun recordsARuleCannotHelpWithOfferNone() {
        MessageTypes.withFixedCategory.forEach { type ->
            assertNull(type, ruleRecipientFor(transaction(type, "SOMEONE")))
        }
        assertNull(ruleRecipientFor(transaction(MessageTypes.NONE, "Manual shop")))
        assertNull(ruleRecipientFor(transaction(MessageTypes.UNRECOGNIZED, "Someone")))
        assertNull(ruleRecipientFor(transaction(MessageTypes.PERSON_SEND, null)))
        // Placeholders stand for many different people.
        assertNull(ruleRecipientFor(transaction(MessageTypes.BANK_MPESA_PAYMENT, "M-Pesa recipient")))
        assertNull(ruleRecipientFor(transaction(MessageTypes.PERSON_SEND, "Unknown recipient")))
    }

    @Test
    fun uncategorizedIsNeverOfferedAsARule() {
        val existing = transaction(MessageTypes.PERSON_SEND, "JOHN DOE")
        assertNull(TransactionFormState(existing = existing, category = "Uncategorized").ruleRecipient)
        assertNull(TransactionFormState(existing = existing).ruleRecipient)
    }
}
