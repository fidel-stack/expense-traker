package com.xyrospace.expensetracker.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.xyrospace.expensetracker.data.model.TransactionEntity

@Database(
    entities = [
        TransactionEntity::class,
        CategoryEntity::class,
        RecipientRuleEntity::class,
        PendingReversalEntity::class,
        MpesaReviewRecordEntity::class,
        TransactionReferenceEntity::class,
        PendingReferenceEntity::class,
    ],
    version = 6,
    exportSchema = true,
)
@TypeConverters(TransactionConverters::class)
abstract class ExpenseTrackerDatabase : RoomDatabase() {
    abstract fun transactionDao(): TransactionDao
    abstract fun categoryDao(): CategoryDao
    abstract fun categoryUsageDao(): CategoryUsageDao
    abstract fun reportDao(): ReportDao
    abstract fun recipientRuleDao(): RecipientRuleDao
    abstract fun pendingReversalDao(): PendingReversalDao
    abstract fun mpesaReviewRecordDao(): MpesaReviewRecordDao
    abstract fun transactionReferenceDao(): TransactionReferenceDao
    abstract fun pendingReferenceDao(): PendingReferenceDao

    companion object {
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """CREATE TABLE IF NOT EXISTS categories (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        name TEXT COLLATE NOCASE NOT NULL,
                        icon TEXT NOT NULL,
                        color TEXT NOT NULL
                    )""".trimIndent(),
                )
                database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_categories_name ON categories(name)",
                )
                DefaultCategories.seed(database)
                // Preserve user-created category names already present on legacy transactions.
                database.execSQL(
                    """INSERT OR IGNORE INTO categories (name, icon, color)
                    SELECT DISTINCT TRIM(category), 'category', '#607D8B'
                    FROM transactions
                    WHERE TRIM(category) <> ''""".trimIndent(),
                )

                database.execSQL(
                    """CREATE TABLE IF NOT EXISTS transactions_new (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        amount INTEGER NOT NULL CHECK(amount >= 0),
                        type TEXT NOT NULL CHECK(type IN ('expense', 'income', 'transfer')),
                        category TEXT NOT NULL,
                        recipient TEXT,
                        date INTEGER NOT NULL,
                        source TEXT NOT NULL CHECK(source IN ('mpesa', 'bank', 'manual')),
                        transaction_code TEXT,
                        needs_review INTEGER NOT NULL DEFAULT 0,
                        description TEXT NOT NULL,
                        created_timestamp INTEGER NOT NULL,
                        legacy_id TEXT,
                        FOREIGN KEY(category) REFERENCES categories(name)
                            ON UPDATE CASCADE ON DELETE RESTRICT
                    )""".trimIndent(),
                )
                // Preserve every old row. If legacy references collide, retain the first code;
                // later rows keep their original ID as legacy_id and require review.
                database.execSQL(
                    """INSERT INTO transactions_new (
                        amount, type, category, recipient, date, source,
                        transaction_code, needs_review, description, created_timestamp, legacy_id
                    )
                    SELECT CASE WHEN old.amountMinor = -9223372036854775808
                            THEN 9223372036854775807 ELSE ABS(old.amountMinor) END,
                        CASE old.type
                            WHEN 'INCOME' THEN 'income'
                            WHEN 'TRANSFER' THEN 'transfer'
                            ELSE 'expense'
                        END,
                        CASE WHEN EXISTS (SELECT 1 FROM categories c WHERE c.name = TRIM(old.category) COLLATE NOCASE)
                            THEN (SELECT c.name FROM categories c WHERE c.name = TRIM(old.category) COLLATE NOCASE LIMIT 1)
                            ELSE 'Uncategorized' END,
                        NULL, old.transactionTimestamp,
                        CASE old.source WHEN 'MPESA' THEN 'mpesa' WHEN 'BANK' THEN 'bank' ELSE 'manual' END,
                        CASE WHEN old.reference IS NOT NULL AND NOT EXISTS (
                            SELECT 1 FROM transactions prior
                            WHERE prior.reference = old.reference AND prior.rowid < old.rowid
                        ) THEN old.reference ELSE NULL END,
                        CASE WHEN (old.reference IS NOT NULL AND EXISTS (
                            SELECT 1 FROM transactions prior
                            WHERE prior.reference = old.reference AND prior.rowid < old.rowid
                        )) OR old.amountMinor < 0 OR old.type NOT IN ('INCOME', 'EXPENSE', 'TRANSFER')
                            THEN 1 ELSE 0 END,
                        old.description, old.createdTimestamp, old.id
                    FROM transactions old""".trimIndent(),
                )
                database.execSQL("DROP TABLE transactions")
                database.execSQL("ALTER TABLE transactions_new RENAME TO transactions")
                database.execSQL("CREATE INDEX index_transactions_date ON transactions(date)")
                database.execSQL("CREATE INDEX index_transactions_category ON transactions(category)")
                database.execSQL(
                    "CREATE UNIQUE INDEX index_transactions_transaction_code ON transactions(transaction_code)",
                )
                database.execSQL("CREATE UNIQUE INDEX index_transactions_legacy_id ON transactions(legacy_id)")
                database.execSQL(
                    """CREATE TRIGGER IF NOT EXISTS transactions_legacy_id_immutable
                    BEFORE UPDATE OF legacy_id ON transactions
                    WHEN OLD.legacy_id IS NOT NULL AND NEW.legacy_id IS NOT OLD.legacy_id
                    BEGIN
                        SELECT RAISE(ABORT, 'legacy transaction id is immutable');
                    END""".trimIndent(),
                )

                database.execSQL(
                    """CREATE TABLE IF NOT EXISTS recipient_rules (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        recipient_name TEXT NOT NULL,
                        normalized_recipient TEXT NOT NULL,
                        category TEXT NOT NULL,
                        FOREIGN KEY(category) REFERENCES categories(name)
                            ON UPDATE CASCADE ON DELETE RESTRICT
                    )""".trimIndent(),
                )
                database.execSQL(
                    "CREATE UNIQUE INDEX index_recipient_rules_normalized_recipient ON recipient_rules(normalized_recipient)",
                )
                database.execSQL("CREATE INDEX index_recipient_rules_category ON recipient_rules(category)")
                DatabaseIntegrityTriggers.install(database)
            }
        }

        /**
         * Stage 6: separate transaction fees, a composite external identity, reversal lifecycle
         * columns, and the two tables that hold out-of-order reversals and unclassifiable notices.
         *
         * Every statement is additive or index-level; no row is dropped or rewritten, so amounts,
         * codes, sources, manual entries, categories and recipient rules all survive untouched.
         * Existing rows backfill `message_type` with the empty value, which keeps the previous
         * "one row per code" guarantee for records that were not imported from an SMS.
         */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "ALTER TABLE transactions ADD COLUMN fee_amount_cents INTEGER NOT NULL DEFAULT 0",
                )
                database.execSQL(
                    "ALTER TABLE transactions ADD COLUMN message_type TEXT NOT NULL DEFAULT ''",
                )
                database.execSQL(
                    "ALTER TABLE transactions ADD COLUMN status TEXT NOT NULL DEFAULT 'active'",
                )
                database.execSQL("ALTER TABLE transactions ADD COLUMN reversed_at INTEGER")
                database.execSQL("ALTER TABLE transactions ADD COLUMN reversal_reference TEXT")

                database.execSQL("DROP INDEX IF EXISTS index_transactions_transaction_code")
                database.execSQL(
                    """CREATE UNIQUE INDEX IF NOT EXISTS index_transactions_transaction_code_message_type
                        ON transactions(transaction_code, message_type)""".trimIndent(),
                )

                database.execSQL(
                    """CREATE TABLE IF NOT EXISTS pending_reversals (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        referenced_code TEXT NOT NULL,
                        amount_cents INTEGER,
                        received_at INTEGER NOT NULL,
                        created_timestamp INTEGER NOT NULL
                    )""".trimIndent(),
                )
                database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_pending_reversals_referenced_code " +
                        "ON pending_reversals(referenced_code)",
                )

                database.execSQL(
                    """CREATE TABLE IF NOT EXISTS mpesa_review_records (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        identity_key TEXT NOT NULL,
                        transaction_code TEXT,
                        amount_cents INTEGER,
                        received_at INTEGER NOT NULL,
                        reason TEXT NOT NULL,
                        status TEXT NOT NULL,
                        resolved_transaction_id INTEGER,
                        created_timestamp INTEGER NOT NULL
                    )""".trimIndent(),
                )
                database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_mpesa_review_records_identity_key " +
                        "ON mpesa_review_records(identity_key)",
                )

                // Idempotent seed: upgrades gain the two Stage 6 categories without touching
                // anything a user has already renamed or recoloured.
                DefaultCategories.seed(database)
                DatabaseIntegrityTriggers.install(database)
            }
        }

        /**
         * Stage 7: multi-source records.
         *
         * The `transactions` table is rebuilt because its `source` CHECK constraint (created in
         * 1 → 2) does not allow the new `ziidi` value, and because Stage 7 adds `currency` and
         * `merchant_key`. SQLite cannot alter a CHECK constraint in place, so a copy-and-swap is
         * the only way to widen it. Every existing row is copied with its original `id`, so
         * transaction IDs, codes, fees, reversals and corrections survive exactly.
         *
         * `transaction_references` and `pending_references` hold cross-source evidence and
         * out-of-order confirmations. Review records gain a `source` column, and their enum text
         * is folded to the documented storage values so `WHERE status = 'open'` matches again.
         */
        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """CREATE TABLE IF NOT EXISTS transactions_new (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        amount INTEGER NOT NULL CHECK(amount >= 0),
                        type TEXT NOT NULL CHECK(type IN ('expense', 'income', 'transfer')),
                        category TEXT NOT NULL,
                        recipient TEXT,
                        date INTEGER NOT NULL,
                        source TEXT NOT NULL CHECK(source IN ('mpesa', 'bank', 'manual', 'ziidi')),
                        transaction_code TEXT,
                        needs_review INTEGER NOT NULL DEFAULT 0,
                        description TEXT NOT NULL,
                        created_timestamp INTEGER NOT NULL,
                        legacy_id TEXT,
                        fee_amount_cents INTEGER NOT NULL DEFAULT 0,
                        message_type TEXT NOT NULL DEFAULT '',
                        status TEXT NOT NULL DEFAULT 'active',
                        reversed_at INTEGER,
                        reversal_reference TEXT,
                        currency TEXT NOT NULL DEFAULT 'KES',
                        merchant_key TEXT NOT NULL DEFAULT '',
                        FOREIGN KEY(category) REFERENCES categories(name)
                            ON UPDATE CASCADE ON DELETE RESTRICT
                    )""".trimIndent(),
                )
                database.execSQL(
                    """INSERT INTO transactions_new (
                        id, amount, type, category, recipient, date, source, transaction_code,
                        needs_review, description, created_timestamp, legacy_id, fee_amount_cents,
                        message_type, status, reversed_at, reversal_reference, currency, merchant_key
                    )
                    SELECT id, amount, type, category, recipient, date, source, transaction_code,
                        needs_review, description, created_timestamp, legacy_id, fee_amount_cents,
                        message_type, status, reversed_at, reversal_reference, 'KES', ''
                    FROM transactions""".trimIndent(),
                )
                database.execSQL("DROP TABLE transactions")
                database.execSQL("ALTER TABLE transactions_new RENAME TO transactions")
                database.execSQL("CREATE INDEX index_transactions_date ON transactions(date)")
                database.execSQL("CREATE INDEX index_transactions_category ON transactions(category)")
                database.execSQL(
                    """CREATE UNIQUE INDEX index_transactions_transaction_code_message_type
                        ON transactions(transaction_code, message_type)""".trimIndent(),
                )
                database.execSQL("CREATE UNIQUE INDEX index_transactions_legacy_id ON transactions(legacy_id)")
                database.execSQL("CREATE INDEX index_transactions_merchant_key ON transactions(merchant_key)")

                // Cross-source evidence attached to an existing transaction.
                database.execSQL(
                    """CREATE TABLE IF NOT EXISTS transaction_references (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        transaction_id INTEGER NOT NULL,
                        reference_type TEXT NOT NULL,
                        reference_value TEXT NOT NULL,
                        normalized_value TEXT NOT NULL,
                        event_type TEXT NOT NULL,
                        created_timestamp INTEGER NOT NULL,
                        FOREIGN KEY(transaction_id) REFERENCES transactions(id)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )""".trimIndent(),
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_transaction_references_transaction_id " +
                        "ON transaction_references(transaction_id)",
                )
                database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS " +
                        "index_transaction_references_reference_type_normalized_value " +
                        "ON transaction_references(reference_type, normalized_value)",
                )

                // A confirmation that arrived before the notification it confirms.
                database.execSQL(
                    """CREATE TABLE IF NOT EXISTS pending_references (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        reference_type TEXT NOT NULL,
                        reference_value TEXT NOT NULL,
                        normalized_value TEXT NOT NULL,
                        counterpart_type TEXT NOT NULL,
                        counterpart_value TEXT,
                        event_type TEXT NOT NULL,
                        amount_cents INTEGER,
                        occurred_at INTEGER NOT NULL,
                        created_timestamp INTEGER NOT NULL
                    )""".trimIndent(),
                )
                database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS " +
                        "index_pending_references_reference_type_normalized_value " +
                        "ON pending_references(reference_type, normalized_value)",
                )

                database.execSQL(
                    "ALTER TABLE mpesa_review_records ADD COLUMN source TEXT NOT NULL DEFAULT 'mpesa'",
                )
                // Fold previously implicit enum names onto the documented storage values so the
                // open-review queries match both old and new rows.
                database.execSQL("UPDATE mpesa_review_records SET status = LOWER(status)")
                database.execSQL("UPDATE mpesa_review_records SET reason = LOWER(reason)")

                DefaultCategories.seed(database)
                DatabaseIntegrityTriggers.install(database)
            }
        }

        /** Additive: every saved rule stays a category rule until the user says otherwise. */
        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "ALTER TABLE recipient_rules ADD COLUMN is_own_account INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        /** Adds `Self transfer` and gives it to own accounts that had no category. */
        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(database: SupportSQLiteDatabase) {
                DefaultCategories.seed(database)
                database.execSQL(
                    "UPDATE recipient_rules SET category = 'Self transfer' " +
                        "WHERE is_own_account = 1 AND category = 'Uncategorized'",
                )
            }
        }

        fun seedDefaultCategories(database: SupportSQLiteDatabase) {
            DefaultCategories.seed(database)
        }
    }
}
