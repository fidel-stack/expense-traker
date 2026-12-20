package com.xyrospace.expensetracker.parser.bank

import java.util.Locale

/**
 * Recognises M-Pesa "send to bank" services such as `Co-operative Bank Money Transfer`.
 *
 * A service name is only accepted when it is one of the known bank aliases *and* ends with an
 * explicit money-transfer suffix. That is what stops an ordinary merchant whose name happens to
 * contain `Bank` from being booked as a transfer between the user's own accounts, while keeping
 * the vocabulary in one maintainable place instead of scattering bank names through patterns.
 */
object BankTransferServices {

    /** One recognised service: the display name stored as the recipient and its printed aliases. */
    data class Service(val recipientName: String, val aliases: List<String>)

    private val SERVICES = listOf(
        Service(
            recipientName = "Co-operative Bank",
            aliases = listOf(
                "CO-OPERATIVE BANK", "COOPERATIVE BANK", "CO-OP BANK", "COOP BANK",
                "CO-OPERATIVE", "COOP",
            ),
        ),
        Service(recipientName = "Equity Bank", aliases = listOf("EQUITY BANK", "EQUITY")),
        Service(recipientName = "KCB Bank", aliases = listOf("KCB BANK", "KCB")),
        Service(recipientName = "Absa Bank", aliases = listOf("ABSA BANK", "ABSA")),
        Service(recipientName = "NCBA Bank", aliases = listOf("NCBA BANK", "NCBA")),
        Service(
            recipientName = "Standard Chartered",
            aliases = listOf("STANDARD CHARTERED BANK", "STANDARD CHARTERED", "STANCHART"),
        ),
        Service(recipientName = "Family Bank", aliases = listOf("FAMILY BANK", "FAMILY")),
        Service(
            recipientName = "DTB Bank",
            aliases = listOf("DIAMOND TRUST BANK", "DIAMOND TRUST", "DTB BANK", "DTB"),
        ),
        Service(recipientName = "Stanbic Bank", aliases = listOf("STANBIC BANK", "STANBIC")),
        Service(recipientName = "I&M Bank", aliases = listOf("I&M BANK", "IM BANK", "I&M", "IM")),
    )

    /** `MONEY TRANSFER` and `BANK TRANSFER` are the only accepted suffixes. */
    private val SUFFIX = Regex("""^(.*?)\s*(BANK\s*)?(?:MONEY\s*TRANSFER|BANK\s*TRANSFER)$""", RegexOption.IGNORE_CASE)

    /**
     * Returns the canonical recipient name for a bank-transfer service, or null when the text is
     * not exactly a recognised service.
     */
    fun canonicalRecipient(serviceText: String): String? {
        val normalized = normalize(serviceText)
        if (normalized.isEmpty()) return null
        val match = SUFFIX.matchEntire(normalized) ?: return null
        val base = normalize(match.groupValues[1])
        return SERVICES.firstOrNull { service -> service.aliases.any { normalize(it) == base } }
            ?.recipientName
    }

    /** True when the text names any supported bank, used only to label a message as bank-originated. */
    fun mentionsKnownBank(text: String): Boolean {
        val normalized = normalize(text)
        return SERVICES.any { service -> service.aliases.any { normalize(it) in normalized } }
    }

    private fun normalize(value: String): String =
        value.trim().uppercase(Locale.ROOT).replace(Regex("""\s+"""), " ")
}
