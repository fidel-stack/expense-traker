# Architecture

## How a message becomes a transaction

```text
SMS_RECEIVED broadcast
  └─ SmsReceiver                 decodes sender and time only
      └─ SmsMonitoringCoordinator   tracking on? permission granted? sender allowed?
          └─ FinancialSmsProcessor     first place the message text is read
              ├─ MpesaParser              sender MPESA
              ├─ ZiidiSmsParser           sender ZIIDI
              └─ BankSmsParser            every other allowed sender
                  └─ Room                    transaction, provider references, review records
```

- Senders are compared exactly, ignoring case. A lookalike such as `MPESA-ALERT` never matches.
- Parsers are plain Kotlin without Android dependencies, so every format is covered by unit tests.
- A financial message that no parser understands is held for review. Nothing is guessed.
- The same event reported by two senders becomes one transaction: both reports carry the same code
  and message type, and `(transaction_code, message_type)` is unique.

## Database

The Room database is `ExpenseTrackerDatabase`, currently schema version 6. Schema snapshots are checked in under `app/schemas/`.

- The 1 → 2 migration preserves Stage 1 transaction fields and stores the former text ID in `legacy_id`; old custom category names are retained. Legacy duplicate references are retained as rows, with duplicate codes cleared and flagged for review.
- The 2 → 3 migration is additive: it adds `fee_amount_cents`, `message_type`, `status`, `reversed_at` and `reversal_reference`, replaces the code-only unique index with a unique `(transaction_code, message_type)` index, adds the `pending_reversals` and `mpesa_review_records` tables, and idempotently seeds the two Stage 6 categories.
- The 3 → 4 migration copies every transaction into a rebuilt table with its original `id` (SQLite cannot widen the `source` CHECK constraint in place, so `ziidi` requires the swap), adds `currency` and `merchant_key`, adds the `transaction_references` and `pending_references` tables, gives review records a `source` column with their enum text folded to the documented storage values, and idempotently seeds the three Stage 7 categories.
- The 4 → 5 migration adds `is_own_account` to `recipient_rules`, and the 5 → 6 migration seeds the `Self transfer` category.

No row is dropped, and no migration has a destructive fallback.

## Financial rules

Enforced by the schema and queries:

- Amounts and fees are integer cents; a fee is stored separately and never folded into the principal.
- Transfers and income never contribute to expense principal; reversed records contribute no principal.
- A reversal preserves the fee that was charged but treats it as unconfirmed: no notice says whether M-Pesa refunded it, so the fee is shown on the record, excluded from totals and flagged for review rather than assumed kept or refunded.
- M-Pesa timestamps are always interpreted in `Africa/Nairobi`, never in the device zone, so the same notice books the same instant on any device.
- One M-Pesa code may carry several events (`person_send`, `fuliza_fee`, …) via the composite identity. A record migrated from schema v2 carries an empty `message_type` and owns its code outright, so re-importing the same notice cannot duplicate it.
- Balances and Fuliza limits are never stored or used as amounts, and message bodies are never persisted.
- One economic event produces one transaction. Additional provider references (a bank reference, a Ziidi confirmation) attach to the row that already exists, and a confirmation that arrives before the notification it confirms is held in `pending_references` rather than booked twice.
- A masked account number, phone number or recipient is never stored; a bank payment with an unidentifiable recipient is booked with a safe label and flagged for review.
