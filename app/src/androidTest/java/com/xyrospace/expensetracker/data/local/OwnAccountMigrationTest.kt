package com.xyrospace.expensetracker.data.local

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The 4 → 5 migration keeps every rule and transaction, and makes no rule an own account. */
@RunWith(AndroidJUnit4::class)
class OwnAccountMigrationTest {
    @Test
    fun migrationFromVersionFourKeepsRulesAndTransactions() {
        val helper = MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            ExpenseTrackerDatabase::class.java,
        )
        helper.createDatabase(NAME, 4).apply {
            DefaultCategories.seed(this)
            execSQL(
                """INSERT INTO recipient_rules (id, recipient_name, normalized_recipient, category)
                   VALUES (7, 'Naivas', 'naivas', 'Food')""",
            )
            execSQL(
                """INSERT INTO transactions (id, amount, type, category, recipient, date, source,
                    needs_review, description, created_timestamp) VALUES
                    (42, 50000, 'expense', 'Food', 'Naivas', 1000, 'mpesa', 0, 'kept', 1500)""",
            )
            close()
        }

        val migrated =
            helper.runMigrationsAndValidate(NAME, 5, true, ExpenseTrackerDatabase.MIGRATION_4_5)

        migrated.query(
            "SELECT id, recipient_name, normalized_recipient, category, is_own_account FROM recipient_rules",
        ).use { cursor ->
            assertEquals(1, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals(7L, cursor.getLong(0))
            assertEquals("Naivas", cursor.getString(1))
            assertEquals("naivas", cursor.getString(2))
            assertEquals("Food", cursor.getString(3))
            assertEquals(0, cursor.getInt(4))
        }
        migrated.query("SELECT id, amount, description FROM transactions").use { cursor ->
            assertEquals(1, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals(42L, cursor.getLong(0))
            assertEquals(50_000L, cursor.getLong(1))
            assertEquals("kept", cursor.getString(2))
        }
        migrated.close()
    }

    @Test
    fun migrationFromVersionFiveAddsSelfTransferAndChangesNothingElse() {
        val helper = MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            ExpenseTrackerDatabase::class.java,
        )
        helper.createDatabase(NAME_FIVE, 5).apply {
            DefaultCategories.all.filterNot { it.name == "Self transfer" }.forEach {
                execSQL(
                    "INSERT INTO categories (name, icon, color) VALUES (?, ?, ?)",
                    arrayOf(it.name, it.icon, it.color),
                )
            }
            execSQL("UPDATE categories SET color = '#000000' WHERE name = 'Food'")
            execSQL(
                """INSERT INTO recipient_rules
                   (id, recipient_name, normalized_recipient, category, is_own_account) VALUES
                   (1, 'Shop', 'shop', 'Food', 0),
                   (2, 'Second number', 'second number', 'Uncategorized', 1),
                   (3, 'Savings', 'savings', 'Bank transfer', 1)""",
            )
            close()
        }

        val migrated =
            helper.runMigrationsAndValidate(NAME_FIVE, 6, true, ExpenseTrackerDatabase.MIGRATION_5_6)

        migrated.query("SELECT category FROM recipient_rules ORDER BY id").use { cursor ->
            val categories = buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
            assertEquals(listOf("Food", "Self transfer", "Bank transfer"), categories)
        }
        migrated.query(
            "SELECT COUNT(*), SUM(name = 'Self transfer'), SUM(color = '#000000') FROM categories",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(DefaultCategories.all.size, cursor.getInt(0))
            assertEquals(1, cursor.getInt(1))
            assertEquals(1, cursor.getInt(2))
        }
        migrated.close()
    }

    private companion object {
        const val NAME = "own-account-migration"
        const val NAME_FIVE = "self-transfer-migration"
    }
}
