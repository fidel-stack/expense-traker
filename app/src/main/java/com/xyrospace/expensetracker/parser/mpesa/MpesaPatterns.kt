package com.xyrospace.expensetracker.parser.mpesa

/**
 * Shared regular-expression fragments for M-Pesa notices.
 *
 * Amounts are kept as text here and converted by [MpesaAmountParser] so no financial value ever
 * passes through a `Float` or `Double`, and every format gets its own pattern instead of one
 * unreadable expression covering the whole message family.
 */
internal object MpesaPatterns {
    /** `260.00`, `3,200.00`, `1,000`. Validation happens in [MpesaAmountParser]. */
    const val AMOUNT = """[0-9][0-9,]*(?:\.[0-9]{1,2})?"""

    /** `14/10/26`, `5/10/26`. Day first, two-digit year. */
    const val DATE = """\d{1,2}/\d{1,2}/\d{2}"""

    /** `1:12 PM`, `12:54 PM`. Twelve-hour clock. */
    const val TIME = """\d{1,2}:\d{2}\s*(?:AM|PM)"""

    /** Exactly ten alphanumeric characters followed by `Confirmed`. */
    private const val TRANSACTION_CODE = """([A-Za-z0-9]{10})"""

    private const val CONFIRMED = """Confirmed\.?\s*"""

    /**
     * `ABC1234567 Confirmed. Ksh260.00 …`, `ABC1234567 Confirmed.Ksh260.00 …`, and the same with
     * no space at all after the period. The fixed ten-character code plus the literal `Confirmed`
     * means `Confirmed.` itself can never be swallowed into the code, and no whitespace after the
     * period is required.
     */
    val CODE_PREFIX = Regex("""^$TRANSACTION_CODE\s*$CONFIRMED""", RegexOption.IGNORE_CASE)

    /** `Reversal of transaction ABC1234567 has been successfully reversed …` */
    val REVERSAL = Regex(
        """Reversal\s+of\s+transaction\s+([A-Za-z0-9]{10})""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Any standalone ten-character code. Callers additionally require a digit, which rules out
     * ordinary ten-letter words, so only something shaped like a M-Pesa code is ever picked up.
     */
    val ANY_CODE = Regex("""\b([A-Za-z0-9]{10})\b""")

    val FULIZA_FEE = Regex(
        """Fuliza\s+M-Pesa\s+amount\s+is\s+Ksh\s*($AMOUNT)\s*\.\s*""" +
            """Fee\s+charged\s+Ksh\s*($AMOUNT)""",
        RegexOption.IGNORE_CASE,
    )

    val FULIZA_REPAYMENT = Regex(
        """Ksh\s*($AMOUNT)\s+from\s+your\s+M-PESA\s+has\s+been\s+used\s+to\s+""" +
            """(fully|partially)\s+pay\s+your\s+outstanding\s+Fuliza\s+M-PESA""",
        RegexOption.IGNORE_CASE,
    )

    val WITHDRAWAL_HEAD = Regex(
        """^on\s+($DATE)\s+at\s+($TIME)\s*Withdraw\s+Ksh\s*($AMOUNT)\s+from\s+\d+\s*-\s*""",
        RegexOption.IGNORE_CASE,
    )

    val CASH_DEPOSIT = Regex(
        """^Give\s+Ksh\s*($AMOUNT)\s+cash\s+to\s+(.+?)\s+on\s+($DATE)\s+at\s+($TIME)""",
        RegexOption.IGNORE_CASE,
    )

    val AIRTIME = Regex(
        """^You\s+bought\s+Ksh\s*($AMOUNT)\s+of\s+airtime\s+on\s+($DATE)\s+at\s+($TIME)""",
        RegexOption.IGNORE_CASE,
    )

    val MERCHANT = Regex(
        """^Ksh\s*($AMOUNT)\s+paid\s+to\s+(.+?)\s+on\s+($DATE)\s+at\s+($TIME)""",
        RegexOption.IGNORE_CASE,
    )

    val PAYBILL = Regex(
        """^Ksh\s*($AMOUNT)\s+sent\s+to\s+(.+?)\s+for\s+account\s+(.+?)\s+on\s+""" +
            """($DATE)\s+at\s+($TIME)""",
        RegexOption.IGNORE_CASE,
    )

    val PERSON_SEND = Regex(
        """^Ksh\s*($AMOUNT)\s+sent\s+to\s+(.+?)\s+on\s+($DATE)\s+at\s+($TIME)""",
        RegexOption.IGNORE_CASE,
    )

    val MONEY_RECEIVED = Regex(
        """^You\s+have\s+received\s+Ksh\s*($AMOUNT)\s+from\s+(.+?)\s+on\s+""" +
            """($DATE)\s+at\s+($TIME)""",
        RegexOption.IGNORE_CASE,
    )

    /** Separately charged fee. Never used for airtime, which M-Pesa does not charge one for. */
    val TRANSACTION_FEE = Regex("""Transaction\s+cost,\s*Ksh\s*($AMOUNT)""", RegexOption.IGNORE_CASE)

    /** A fee charged alongside a Fuliza repayment. */
    val FEE_CHARGED = Regex("""Fee\s+charged\s+Ksh\s*($AMOUNT)""", RegexOption.IGNORE_CASE)

    /** Balance and limit notices are never transactions, so their figures are never amounts. */
    private val BALANCE_OR_LIMIT = Regex("""\b(?:balance|limit)\b""", RegexOption.IGNORE_CASE)

    private val PROMOTIONAL = Regex(
        """\b(?:win|winner|winning|congratulations|promo|promotion|promotional|offer|offers|""" +
            """voucher|scratch|discount|download|subscribe|unsubscribe|bundle|bundles|cheap)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val SERVICE_ANNOUNCEMENT = Regex(
        """\b(?:one[\s-]?time[\s-]?pin|OTP|verification code|scheduled maintenance|""" +
            """terms and conditions|service disruption)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** Verbs that describe money actually moving, as opposed to a balance being quoted. */
    private val TRANSACTION_VERB = Regex(
        """\b(?:sent|pay|paid|payment|received|credited|debited|bought|withdraw|withdrawal|deposit)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** Money wording that marks an unstructured notice as financial rather than noise. */
    private val MONEY_WORDING = Regex(
        """\b(?:M-PESA|Fuliza|transaction)\b""",
        RegexOption.IGNORE_CASE,
    )

    // No trailing word boundary: real notices write `Ksh260.00` with no separator after `Ksh`.
    private val HAS_KSH = Regex("Ksh", RegexOption.IGNORE_CASE)

    fun mentionsBalanceOrLimit(text: String): Boolean = BALANCE_OR_LIMIT.containsMatchIn(text)

    /**
     * Promotions, balance/limit quotes and service announcements never become financial records.
     * A balance sentence that also contains a transaction verb still counts as financial, because
     * the balance is only a trailing detail on a real transaction notice.
     */
    fun isClearlyNonFinancial(text: String): Boolean =
        PROMOTIONAL.containsMatchIn(text) ||
            SERVICE_ANNOUNCEMENT.containsMatchIn(text) ||
            (BALANCE_OR_LIMIT.containsMatchIn(text) && !TRANSACTION_VERB.containsMatchIn(text))

    /** An unstructured notice only counts as financial when it quotes money in M-Pesa terms. */
    fun looksFinancial(text: String): Boolean =
        HAS_KSH.containsMatchIn(text) &&
            (TRANSACTION_VERB.containsMatchIn(text) || MONEY_WORDING.containsMatchIn(text))
}
