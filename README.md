# Expense Tracker (Android)

A privacy-focused, offline-first Android expense tracker for Kenyan users. Financial records are stored locally with Room; the app does not use accounts, cloud storage, analytics, or network APIs.

## Current scope

The current foundation includes:

- Kotlin, Jetpack Compose, Material 3, and five bottom-navigation destinations (Home, History, Add, Reports, Settings). Reports and Settings remain placeholders.
- Home dashboard with monthly income/expense summaries, category spending, recent transactions, and Uncategorized review indicators.
- Transaction history grouped by local calendar date, with debounced search (recipient, note, category, reference code) and combined date/category/type filters.
- Transaction details, editing (including source/reference preservation for imported records), and single-record deletion with confirmation.
- Manual expense and income entry in KES, including bank income recorded with source `manual` and no external reference. Amounts are entered with at most two decimals and stored as integer cents.
- Room persistence for transactions, categories, and recipient categorization rules.
- Integer KES minor-unit transaction amounts (`Long`), explicit expense/income/transfer types, and explicit M-Pesa/bank/manual sources.
- Fifteen seeded default categories (including `Fees and charges` and `Fuliza repayment`) and a normalized, unique recipient-rule key.
- Room schema export and explicit version 1 → 2 and 2 → 3 migrations.
- Privacy-first SMS reception: monitoring preference, live permission check, exact-match sender allowlist, and no raw message storage.
- On-device M-Pesa notice parsing covering ten message formats, with integer-cent amounts, extracted transaction fees, Fuliza fees and repayments, reversal reconciliation, composite transaction identity and duplicate prevention.
- Uncategorized/unrecognized financial notices are held for review instead of being booked with a guessed amount.
- History review section, fee and reversal display, and one-tap correction of a bank-originated M-Pesa transfer to income.

Category-management UI and reports remain placeholders. Bank-specific (non-M-Pesa) SMS formats are allowlisted but not parsed; only M-Pesa senders are processed.

## Requirements

- Android SDK Platform 34 (compile/target SDK)
- Android SDK Platform 26 or later to run the app
- JDK 17 or newer

## Build

From the repository root:

```bash
./gradlew assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Tests

Run local JVM tests:

```bash
./gradlew testDebugUnitTest
```

Run Android instrumentation tests with an emulator or connected device:

```bash
./gradlew connectedDebugAndroidTest
```

The unit suite covers the M-Pesa amount/date parsers, all ten supported message formats, fee and reversal accounting, and the SMS processor's duplicate prevention, reversal reconciliation and review handling using in-memory DAO fakes. The instrumentation suite covers transaction CRUD and integrity, category seeding, recipient rules, navigation, the 2 → 3 migration and monthly fee aggregation; it requires an Android device/emulator.

## Database notes

The Room database is `ExpenseTrackerDatabase`, currently schema version 3. Schema snapshots are checked in under `app/schemas/`. The 1 → 2 migration preserves Stage 1 transaction fields and stores the former text ID in `legacy_id`; old custom category names are retained. Legacy duplicate references are retained as rows, with duplicate codes cleared and flagged for review. The 2 → 3 migration is additive: it adds `fee_amount_cents`, `message_type`, `status`, `reversed_at` and `reversal_reference`, replaces the code-only unique index with a unique `(transaction_code, message_type)` index, adds the `pending_reversals` and `mpesa_review_records` tables, and idempotently seeds the two Stage 6 categories. No row is rewritten and neither migration has a destructive fallback.

Financial rules enforced by the schema and queries:

- Amounts and fees are integer cents; a fee is stored separately and never folded into the principal.
- Transfers and income never contribute to expense principal; reversed records contribute no principal.
- A reversal preserves the fee that was charged but treats it as unconfirmed: no notice says whether M-Pesa refunded it, so the fee is shown on the record, excluded from totals and flagged for review rather than assumed kept or refunded.
- M-Pesa timestamps are always interpreted in `Africa/Nairobi`, never in the device zone, so the same notice books the same instant on any device.
- One M-Pesa code may carry several events (`person_send`, `fuliza_fee`, …) via the composite identity. A record migrated from schema v2 carries an empty `message_type` and owns its code outright, so re-importing the same notice cannot duplicate it.
- Balances and Fuliza limits are never stored or used as amounts, and message bodies are never persisted.

