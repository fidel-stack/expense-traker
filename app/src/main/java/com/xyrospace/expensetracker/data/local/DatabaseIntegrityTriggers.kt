package com.xyrospace.expensetracker.data.local

import androidx.sqlite.db.SupportSQLiteDatabase

object DatabaseIntegrityTriggers {
    fun install(database: SupportSQLiteDatabase) {
        database.execSQL(
            """CREATE TRIGGER IF NOT EXISTS transactions_validate_insert
            BEFORE INSERT ON transactions
            BEGIN
                SELECT CASE WHEN NEW.amount < 0
                    THEN RAISE(ABORT, 'transaction amount must be non-negative') END;
                SELECT CASE WHEN NEW.type NOT IN ('expense', 'income', 'transfer')
                    THEN RAISE(ABORT, 'invalid transaction type') END;
                SELECT CASE WHEN NEW.source NOT IN ('mpesa', 'bank', 'manual', 'ziidi')
                    THEN RAISE(ABORT, 'invalid transaction source') END;
            END""".trimIndent(),
        )
        database.execSQL(
            """CREATE TRIGGER IF NOT EXISTS transactions_validate_update
            BEFORE UPDATE OF amount, type, source ON transactions
            BEGIN
                SELECT CASE WHEN NEW.amount < 0
                    THEN RAISE(ABORT, 'transaction amount must be non-negative') END;
                SELECT CASE WHEN NEW.type NOT IN ('expense', 'income', 'transfer')
                    THEN RAISE(ABORT, 'invalid transaction type') END;
                SELECT CASE WHEN NEW.source NOT IN ('mpesa', 'bank', 'manual', 'ziidi')
                    THEN RAISE(ABORT, 'invalid transaction source') END;
            END""".trimIndent(),
        )
        // Stage 6: fees are money leaving the user, so they can never be negative, and a reversed
        // record is the only one allowed to carry reversal metadata.
        database.execSQL(
            """CREATE TRIGGER IF NOT EXISTS transactions_validate_fees_insert
            BEFORE INSERT ON transactions
            BEGIN
                SELECT CASE WHEN NEW.fee_amount_cents < 0
                    THEN RAISE(ABORT, 'transaction fee must be non-negative') END;
                SELECT CASE WHEN NEW.status NOT IN ('active', 'reversed')
                    THEN RAISE(ABORT, 'invalid transaction status') END;
                SELECT CASE WHEN NEW.status <> 'reversed' AND NEW.reversed_at IS NOT NULL
                    THEN RAISE(ABORT, 'only a reversed transaction may carry reversal metadata') END;
            END""".trimIndent(),
        )
        database.execSQL(
            """CREATE TRIGGER IF NOT EXISTS transactions_validate_fees_update
            BEFORE UPDATE OF fee_amount_cents, status, reversed_at ON transactions
            BEGIN
                SELECT CASE WHEN NEW.fee_amount_cents < 0
                    THEN RAISE(ABORT, 'transaction fee must be non-negative') END;
                SELECT CASE WHEN NEW.status NOT IN ('active', 'reversed')
                    THEN RAISE(ABORT, 'invalid transaction status') END;
                SELECT CASE WHEN NEW.status <> 'reversed' AND NEW.reversed_at IS NOT NULL
                    THEN RAISE(ABORT, 'only a reversed transaction may carry reversal metadata') END;
            END""".trimIndent(),
        )
    }
}
