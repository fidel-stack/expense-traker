package com.xyrospace.expensetracker.ui.navigation

internal object Routes {
    const val HOME = "home"
    const val HISTORY = "history"
    const val ADD = "add"
    const val REPORTS = "reports"
    const val SETTINGS = "settings"
    const val CATEGORIES = "settings/categories"
    const val SENDERS = "settings/senders"
    const val RULES = "settings/rules"
    const val KEYWORDS = "settings/keywords"

    const val TRANSACTION_DETAIL = "transaction/{transactionId}"
    const val TRANSACTION_EDIT = "transaction/{transactionId}/edit"

    fun transactionDetail(id: Long) = "transaction/$id"
    fun transactionEdit(id: Long) = "transaction/$id/edit"

    /** In the order of the navigation bar. */
    val TABS = listOf(HOME, HISTORY, ADD, REPORTS, SETTINGS)

    /** The tab a screen belongs to. Transactions are opened from the history. */
    fun tabOf(route: String?): String? = when {
        route == null -> null
        route.startsWith("transaction/") -> HISTORY
        else -> route.substringBefore('/').takeIf { it in TABS }
    }

    private fun depthOf(route: String?): Int = when (route) {
        null, in TABS -> 0
        TRANSACTION_EDIT -> 2
        else -> 1
    }

    /**
     * Whether going from one screen to another moves right along the bar, or deeper into a tab.
     * Going back always gives the opposite answer, so a screen leaves the way it came.
     */
    fun isForward(from: String?, to: String?): Boolean {
        val fromTab = TABS.indexOf(tabOf(from))
        val toTab = TABS.indexOf(tabOf(to))
        return if (fromTab == toTab) depthOf(to) > depthOf(from) else toTab > fromTab
    }
}
