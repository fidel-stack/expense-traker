# Expense Tracker (Android)

A privacy-focused, offline-first Android expense tracker for Kenyan users. Financial records are stored locally with Room; the app does not use accounts, cloud storage, analytics, or network APIs.

## Current scope

The current foundation includes:

- Kotlin, Jetpack Compose, Material 3, and five bottom-navigation destinations (Home, History, Add, Reports, Settings).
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

Stage 7 adds multi-source processing: M-Pesa-to-bank transfers, Co-operative Bank confirmations of those transfers, bank-to-M-Pesa payments, bank bill payments, Ziidi investments and withdrawals (M-Pesa `sent to ZIIDI` and the `ZIDII` sender), cross-source reconciliation by shared M-Pesa reference, and merchant categorisation by recipient rule, subscription keyword or recurrence.

Stage 8 adds successful card payments. They keep their original currency, unsuccessful and declined payments are ignored, and amounts in other currencies are shown beside the KES totals without conversion.

Stage 9 adds recipient rules: change the category of an imported transaction and answer "Apply to all payments to this recipient?", or manage rules in Settings.

Stage 10 categorises well-known merchants (for example Uber, Naivas, KPLC and Jumia) with built-in keywords. Recipient rules and subscription keywords take priority, and payments to people are never matched by keyword.

Stage 11 adds category reminders: a local notification asks for a category when a new transaction has none, and opens that transaction when tapped. Turn it on in Settings.

Stage 12 lets any transaction be marked as a transfer between your own accounts, and changed back. Transfers stay out of the totals; their fees do not.

Stage 13 adds own accounts: a recipient rule can say that a name is your own account, so later transactions with it are recorded as transfers automatically. Such transfers are filed under `Self transfer`, and choosing that category always makes a transaction a transfer.

Stage 14 adds reports and the remaining settings:

- **Reports:** income against expenses for 3, 6 or 12 months, spending by category compared with the month before, and a day-by-day spending trend. A running month is compared with the same days of the previous one. Totals follow the same rules as the dashboard.
- **Categories:** add, rename, recolor and remove categories. Removing one moves its transactions and recipient rules to a category you choose. Categories the app fills in itself keep their name.
- **Currency:** choose the currency of the totals, the reports and new manual transactions (KES by default). Nothing is ever converted.
- **Export:** save every transaction as a CSV file.
- **App lock:** a PIN of 4 to 8 digits, optionally with a fingerprint. Only a salted PBKDF2 hash is stored, and repeated wrong attempts have to wait. A forgotten PIN can be replaced with the phone's own screen lock, if it had one when the PIN was set.

Stage 15 reworks settings and navigation:

- **SMS permission:** turning tracking off also gives the SMS permission back. Android 13 and later remove it shortly after the app is left; on older versions settings links to Android's own page.
- **Settings:** grouped into sections, with allowed senders, recipient rules and subscription keywords on pages of their own.
- **Appearance:** follow the phone, always light or always dark.
- **Navigation:** a floating bar that screens scroll behind, and screens that slide in the direction of the tab or page being opened.

Only formats backed by a real template are recognised: the Co-operative Bank confirmation, outgoing M-Pesa, bill-payment and card-payment shapes. Other banks' messages are allowlisted and, when clearly financial, held for review rather than guessed at.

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

The unit suite covers the M-Pesa amount/date parsers, the supported M-Pesa, bank and Ziidi message formats, fee and reversal accounting, subscription keyword and recurrence rules, and the SMS processor's duplicate prevention, cross-source reconciliation and review handling using in-memory DAO fakes. The instrumentation suite covers transaction CRUD and integrity, category seeding, recipient rules, navigation, the 2 → 3 and 3 → 4 migrations, cross-source reference uniqueness and monthly fee aggregation; it requires an Android device/emulator.

## Database notes

The Room database is `ExpenseTrackerDatabase`, currently schema version 6. Schema snapshots are checked in under `app/schemas/`. The 1 → 2 migration preserves Stage 1 transaction fields and stores the former text ID in `legacy_id`; old custom category names are retained. Legacy duplicate references are retained as rows, with duplicate codes cleared and flagged for review. The 2 → 3 migration is additive: it adds `fee_amount_cents`, `message_type`, `status`, `reversed_at` and `reversal_reference`, replaces the code-only unique index with a unique `(transaction_code, message_type)` index, adds the `pending_reversals` and `mpesa_review_records` tables, and idempotently seeds the two Stage 6 categories. The 3 → 4 migration copies every transaction into a rebuilt table with its original `id` (SQLite cannot widen the `source` CHECK constraint in place, so `ziidi` requires the swap), adds `currency` and `merchant_key`, adds the `transaction_references` and `pending_references` tables, gives review records a `source` column with their enum text folded to the documented storage values, and idempotently seeds the three Stage 7 categories. The 4 → 5 migration adds `is_own_account` to `recipient_rules`, and the 5 → 6 migration seeds the `Self transfer` category. No row is dropped, and no migration has a destructive fallback.

Financial rules enforced by the schema and queries:

- Amounts and fees are integer cents; a fee is stored separately and never folded into the principal.
- Transfers and income never contribute to expense principal; reversed records contribute no principal.
- A reversal preserves the fee that was charged but treats it as unconfirmed: no notice says whether M-Pesa refunded it, so the fee is shown on the record, excluded from totals and flagged for review rather than assumed kept or refunded.
- M-Pesa timestamps are always interpreted in `Africa/Nairobi`, never in the device zone, so the same notice books the same instant on any device.
- One M-Pesa code may carry several events (`person_send`, `fuliza_fee`, …) via the composite identity. A record migrated from schema v2 carries an empty `message_type` and owns its code outright, so re-importing the same notice cannot duplicate it.
- Balances and Fuliza limits are never stored or used as amounts, and message bodies are never persisted.
- One economic event produces one transaction. Additional provider references (a bank reference, a Ziidi confirmation) attach to the row that already exists, and a confirmation that arrives before the notification it confirms is held in `pending_references` rather than booked twice.
- A masked account number, phone number or recipient is never stored; a bank payment with an unidentifiable recipient is booked with a safe label and flagged for review.

