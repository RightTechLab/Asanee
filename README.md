# Asanee

**English** | [ภาษาไทย](README.th.md)

[![License: MIT](https://img.shields.io/badge/License-MIT-green)](LICENSE)
![Rust](https://img.shields.io/badge/Rust-stable-orange?logo=rust)
![Kotlin Multiplatform](https://img.shields.io/badge/Kotlin-Multiplatform-7F52FF?logo=kotlin)
![Platform](https://img.shields.io/badge/Platform-iOS%20%7C%20Android-lightgrey)
![Payments](https://img.shields.io/badge/Payments-Bitcoin%20Lightning-F18A4A)

<p align="center">
  <img src="assets/readme/asanee-logo.png" alt="Asanee" width="160">
</p>

<p align="center">A Bitcoin Lightning wallet that splits your money into pockets</p>

---

**Asanee** is a Lightning wallet for iPhone and Android that works on top of your own [LNbits](https://lnbits.com) account. Put money aside in pockets, give each pocket its own Lightning address, and pay from whichever one you choose. The app talks to your LNbits server, to the payees you scan, and to public price feeds. There is no Asanee server.

Version 2.0 is a rewrite of the Expo app. It connects through LNbits, where the old app used Nostr Wallet Connect, and it does not bring the old app's wallets across.

> [!IMPORTANT]
> Asanee is beta software. Start with small amounts. The money is on the LNbits server you connect to, so whoever runs that server holds it. It is self-custodial only when you run the server yourself.

## Download

- **Android.** Get the APK from [Releases](https://github.com/RightTechLab/Asanee/releases/latest). It needs Android 8.0 and a 64-bit ARM phone, and installs as "Asanee Next" beside the old app.
- **iPhone.** In testing on TestFlight. iOS 15 or later.

## Features

- **Pockets.** Each pocket is an LNbits wallet of its own, with a name, an icon, a color and a savings goal. Drag money from one to another.
- **Lightning addresses.** One for each pocket, when the server has the LNURLp extension.
- **Receiving.** An address QR that stays the same, or an invoice for a set amount.
- **Paying.** Scan or paste an invoice, a Lightning address or an LNURL. The confirmation shows the most the fee can be.
- **No double payments.** A payment whose result is unknown shows as being checked, never as failed, until there is proof.
- **Baht.** Amounts in sats or baht, at the live BTC/THB rate.
- **History.** By month, pocket and direction.
- **Privacy and safety.** Face ID or fingerprint on opening and before paying, hidden balances, and credentials kept in the Keychain or Keystore.
- **Several accounts,** including LNbits logins with two-factor codes.
- **Thai and English,** in dark and light themes.

### Known limits

- Notices of incoming money can be late. On an iPhone they stop when the app is swiped away. There is no push server.
- Nostr Wallet Connect works in the Rust core, but the app does not offer it yet.

## Architecture

```
┌───────────────────────────────────────────────┐
│  Compose Multiplatform UI (shared)            │
│  androidApp            iosApp                 │
├───────────────────────────────────────────────┤
│  asaneeFfi: Kotlin bindings made by UniFFI    │
├───────────────────────────────────────────────┤
│  asanee-ffi: the app's API (accounts, pockets,│
│  payments, history, settings)                 │
├───────────────────────────────────────────────┤
│  asanee-core: SQLite ledger, payments,        │
│  LNbits, NWC, LNURL, BTC/THB rate             │
└───────────────────────────────────────────────┘
```

All business logic lives in Rust. Money is integer millisats (`Msat(i64)`), never a float. The Kotlin layer draws screens and holds platform code: Keychain and Keystore for secrets, the camera, biometrics and notices.

## Repository layout

```
Asanee/
├── asanee-core/          # Rust: ledger, payments, LNbits, NWC, LNURL, rates
│   └── tests/            # integration tests against fake LNbits servers and Nostr relays
├── asanee-ffi/
│   ├── rust/             # Rust: the API the app calls, exported through UniFFI
│   ├── app/              # Kotlin Multiplatform project: shared, androidApp, iosApp, asaneeFfi
│   └── scripts/          # build, test and device scripts
├── assets/               # images
└── App.tsx, screens/ …   # the old Expo app (0.0.x)
```

## Build & Run

### Prerequisites

- [Rust](https://rustup.rs/) stable (edition 2024)
- Xcode, for iOS builds and for the Rust libraries the app links
- Android Studio or the Android SDK, plus `cargo-ndk`, for Android builds
- Python 3

The Kotlin Toolchain bootstraps itself through `./kotlin` in `asanee-ffi/app`. No separate install is needed.

### Rust core

```bash
cargo test
```

### Mobile app

```bash
cd asanee-ffi
scripts/ffi.sh build          # build the Rust libraries and Kotlin bindings (needs macOS)
scripts/ffi.sh test           # cargo test, then Kotlin tests on the Android host JVM and an iOS simulator
scripts/ui-test.sh            # Compose UI tests on an iOS simulator

scripts/device.sh             # install on a connected iPhone
scripts/android-device.sh     # install on a connected Android device
```

The device scripts install the app as "Asanee Next" (`com.krittakrub.asanee.dev`), so it sits beside the old app and never touches its data. An iPhone needs your Apple Team ID in `asanee-ffi/.team`. Android signs with the key named in `asanee-ffi/app/androidApp/keystore.properties`. Neither file is in git.

## Reporting bugs

Please open an [issue](https://github.com/RightTechLab/Asanee/issues) with your device, the app version, and the steps that lead to the bug. Never post a password, a token or a wallet key.

## Privacy

Asanee collects no data and has no server of its own. See the [Privacy Policy](PRIVACY.md).

## License

Asanee is released under the [MIT License](LICENSE). The IBM Plex Sans Thai font in the app is under the [SIL Open Font License](asanee-ffi/app/shared/FONTS-OFL.txt).
