package com.xyrospace.expensetracker.ui

import com.xyrospace.expensetracker.data.local.DefaultCategories
import com.xyrospace.expensetracker.ui.components.categoryIconFor
import org.junit.Assert.assertEquals
import org.junit.Test

class CategoryIconTest {
    @Test
    fun onlyUncategorizedShowsAQuestionMark() {
        val questionMark = categoryIconFor("unknown").name
        val shown = DefaultCategories.all.filter { categoryIconFor(it.icon).name == questionMark }
        assertEquals(listOf("Uncategorized"), shown.map { it.name })
    }
}
