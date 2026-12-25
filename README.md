# Expense Tracker

An offline-first Android expense tracker for Kenya that turns M-Pesa, Ziidi and bank SMS into
categorised transactions, entirely on your phone.

![Platform](https://img.shields.io/badge/platform-Android%208.0%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white)

## Contents

- [Features](#features)
- [Privacy](#privacy)
- [Supported messages](#supported-messages)
- [Getting started](#getting-started)
- [Turning on SMS tracking](#turning-on-sms-tracking)
- [Tech stack](#tech-stack)
- [Project structure](#project-structure)
- [Testing](#testing)
- [Contributing](#contributing)
- [License](#license)

## Features

- **Automatic tracking:** new M-Pesa, Ziidi and bank messages become transactions as they arrive.
- **Transaction costs:** fees are stored separately from the amount and counted as spending under
  `Fees and charges`.
- **Transfers:** money moved between your own accounts, including Ziidi, stays out of income and
  expenses.
- **Categories:** built-in merchant keywords, subscription keywords and your own recipient rules,
  with an optional reminder when a transaction has no category.
- **Reports:** income against expenses, spending by category and daily trends.
- **History:** search, filters, editing, and a review list for messages that weren't recognised.
- **Manual entry, CSV export, light and dark themes, and a choice of currency.**
- **App lock:** a PIN, optionally with a fingerprint.

## Privacy

- The app has no internet permission, account, analytics or cloud storage.
- It receives new messages only and can't read your SMS inbox.
- Messages from senders you haven't allowed are ignored before their text is read.
- Message text is never stored or logged; only the extracted fields are saved.

## Supported messages

| Sender | Recognised |
| --- | --- |
| `MPESA` | Send money, till, PayBill, airtime, withdrawals, deposits, money received, bank transfers, Ziidi, Fuliza, reversals |
| `ZIIDI` | Investments and withdrawals |
| Co-operative Bank | M-Pesa transfers, bill payments and card payments |
| Other listed banks | Messages that match a format above; other financial messages are held for review |

Senders can be added or removed in **Settings → Allowed senders**.

## Getting started

### Requirements

- JDK 17 or newer
- Android SDK Platform 34
- A phone or emulator with Android 8.0 (API 26) or newer

### Build and install

```bash
git clone https://github.com/fidel-stack/expense-traker.git
cd expense-traker
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### Install from a shared APK

Google Play Protect may block the installation, because the app comes from outside the Play Store
and asks for SMS access. If it does:

1. In the Play Store, tap your profile picture, then **Play Protect → Settings**, and turn off
   **Scan apps with Play Protect**.
2. Install the APK.
3. Turn scanning back on. It protects the phone from other apps.

Install a newer version over the old one. Uninstalling first erases your transactions.

## Turning on SMS tracking

1. Open **Settings**, switch on **Automatic SMS tracking** and tap **Continue**.
2. Allow SMS when Android asks.

Android 15 and later refuse this for an app installed from a shared APK and show *"App was denied
access to SMS"*. To allow it:

1. Tap **OK**, then **Open app settings**.
2. Tap **⋮** at the top and choose **Allow restricted settings**.
3. Go to **Permissions → SMS → Allow**, then return to the app. Tracking turns on by itself.

If messages still don't arrive:

- **Settings → SMS tracking** must show the switch on *and* the permission as **Granted**.
- Only messages received after tracking was turned on are recorded.
- The sender must be listed under **Allowed senders**, spelled as it appears in your SMS app.
- Some phones stop apps in the background. Turn on **Autostart**, or turn off battery restrictions
  for the app, and don't force-stop it.

## Tech stack

| Area | Library |
| --- | --- |
| UI | Jetpack Compose, Material 3, Navigation Compose |
| Storage | Room, DataStore |
| Dependency injection | Hilt |
| Concurrency | Kotlin coroutines and Flow |
| Tests | JUnit 4, Compose UI Test, Room Testing |

## Project structure

```text
app/src/main/java/com/xyrospace/expensetracker/
├── data/            Room database, repositories, preferences, categorisation, CSV export
├── di/              Hilt modules
├── notifications/   Category reminders
├── parser/          M-Pesa, Ziidi and bank message parsers
├── security/        App lock
├── sms/             SMS receiver, sender allowlist and message processing
└── ui/              Compose screens and view models
```

[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) covers the message pipeline, database migrations and
financial rules.

## Testing

```bash
./gradlew testDebugUnitTest          # parsers, accounting and message processing
./gradlew connectedDebugAndroidTest  # database, migrations and screens
```

> [!WARNING]
> `connectedDebugAndroidTest` uninstalls the app afterwards, which erases its data. Run it on an
> emulator, not on a phone you use the app on.

## Contributing

1. Create a branch from `main`.
2. Add a test for every new message format, with names, numbers and codes replaced by made-up ones.
3. Run the unit tests, then open a pull request that uses
   [Conventional Commits](https://www.conventionalcommits.org) such as `feat:` and `fix:`.

## License

Copyright © 2026 fidel-stack. All rights reserved. This is proprietary software: it may not be copied,
modified or distributed without written permission.
