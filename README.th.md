# Asanee

[English](README.md) | **ภาษาไทย**

[![License: MIT](https://img.shields.io/badge/License-MIT-green)](LICENSE)
![Rust](https://img.shields.io/badge/Rust-stable-orange?logo=rust)
![Kotlin Multiplatform](https://img.shields.io/badge/Kotlin-Multiplatform-7F52FF?logo=kotlin)
![Platform](https://img.shields.io/badge/Platform-iOS%20%7C%20Android-lightgrey)
![Payments](https://img.shields.io/badge/Payments-Bitcoin%20Lightning-F18A4A)

<p align="center">
  <img src="assets/readme/asanee-logo.png" alt="Asanee" width="160">
</p>

<p align="center">กระเป๋า Bitcoin Lightning ที่แบ่งเงินเป็นกระเป๋าย่อยได้</p>

---

**Asanee (อัสนี)** เป็นกระเป๋า Lightning สำหรับ iPhone และ Android ที่ทำงานบนบัญชี [LNbits](https://lnbits.com) ของคุณเอง แบ่งเงินเก็บเป็นกระเป๋าย่อย ตั้ง Lightning address ให้แต่ละใบ และเลือกได้ว่าจะจ่ายจากใบไหน แอปติดต่อเฉพาะเซิร์ฟเวอร์ LNbits ของคุณ ผู้รับเงินที่คุณสแกน และบริการราคาสาธารณะ ไม่มีเซิร์ฟเวอร์ของ Asanee

เวอร์ชัน 2.0 เขียนใหม่ทั้งหมดแทนแอป Expo เดิม ตัวใหม่เชื่อมต่อผ่าน LNbits ส่วนแอปเดิมใช้ Nostr Wallet Connect และตัวใหม่ไม่ได้ย้ายกระเป๋าจากแอปเดิมมาให้

> [!IMPORTANT]
> Asanee ยังเป็นรุ่นเบต้า ควรเริ่มจากเงินจำนวนน้อย เงินอยู่บนเซิร์ฟเวอร์ LNbits ที่คุณเชื่อมต่อ คนที่ดูแลเซิร์ฟเวอร์จึงเป็นคนถือเงิน จะเป็น self-custodial ก็ต่อเมื่อคุณรันเซิร์ฟเวอร์เอง

## ดาวน์โหลด

- **Android** โหลด APK จาก [Releases](https://github.com/RightTechLab/Asanee/releases/latest) ใช้ได้กับ Android 8.0 ขึ้นไปบนมือถือ ARM 64 บิต ติดตั้งเป็น "Asanee Next" อยู่คู่กับแอปเดิม
- **iPhone** กำลังทดสอบบน TestFlight ใช้ได้กับ iOS 15 ขึ้นไป

## ฟีเจอร์

- **กระเป๋าย่อย** แต่ละใบเป็นกระเป๋า LNbits ของตัวเอง ตั้งชื่อ ไอคอน สี และเป้าหมายเก็บเงินได้ ลากเงินย้ายระหว่างใบได้
- **Lightning address** ตั้งได้ใบละชื่อ ถ้าเซิร์ฟเวอร์มีส่วนเสริม LNURLp
- **รับเงิน** ใช้ QR ของ address ที่ไม่เปลี่ยน หรือสร้างบิลแบบกำหนดจำนวน
- **จ่ายเงิน** สแกนหรือวางบิล Lightning address หรือ LNURL หน้ายืนยันบอกค่าธรรมเนียมสูงสุดให้ก่อนจ่าย
- **กันจ่ายซ้ำ** ถ้ายังไม่รู้ผลการจ่าย แอปจะขึ้นว่ากำลังตรวจสอบ และไม่บอกว่าล้มเหลวจนกว่าจะมีหลักฐาน
- **เงินบาท** ดูและใส่จำนวนเป็น sats หรือบาท ตามอัตรา BTC/THB ปัจจุบัน
- **ประวัติ** ดูตามเดือน กระเป๋า และเงินเข้าหรือออก
- **ความเป็นส่วนตัวและความปลอดภัย** สแกนหน้าหรือนิ้วตอนเปิดแอปและก่อนจ่าย ซ่อนยอดเงินได้ และเก็บข้อมูลเข้าสู่ระบบใน Keychain หรือ Keystore
- **หลายบัญชี** รองรับ LNbits ที่ใช้รหัสยืนยันสองชั้น
- **ไทยและอังกฤษ** พร้อมโหมดมืดและโหมดสว่าง

### ข้อจำกัดที่รู้แล้ว

- แจ้งเตือนเงินเข้าอาจช้า และบน iPhone จะไม่แจ้งถ้าปัดแอปทิ้ง เพราะยังไม่มีเซิร์ฟเวอร์ push
- Nostr Wallet Connect มีอยู่ใน Rust core แล้ว แต่แอปยังไม่เปิดให้ใช้

## สถาปัตยกรรม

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

business logic ทั้งหมดอยู่ใน Rust เงินเก็บเป็นจำนวนเต็มหน่วย millisat (`Msat(i64)`) ไม่ใช้ทศนิยม ส่วน Kotlin ทำหน้าจอและโค้ดเฉพาะแพลตฟอร์ม ได้แก่ Keychain และ Keystore สำหรับเก็บความลับ กล้อง การสแกนหน้าหรือนิ้ว และการแจ้งเตือน

## โครงสร้าง repo

```
Asanee/
├── asanee-core/          # Rust: บัญชีเงิน การจ่าย LNbits NWC LNURL และอัตราแลกเปลี่ยน
│   └── tests/            # integration test กับ LNbits และ Nostr relay จำลอง
├── asanee-ffi/
│   ├── rust/             # Rust: API ที่แอปเรียก ส่งออกผ่าน UniFFI
│   ├── app/              # โปรเจกต์ Kotlin Multiplatform: shared, androidApp, iosApp, asaneeFfi
│   └── scripts/          # สคริปต์ build, test และติดตั้งลงเครื่อง
├── assets/               # รูปภาพ
└── App.tsx, screens/ …   # แอป Expo เดิม (0.0.x)
```

## Build และรัน

### สิ่งที่ต้องมี

- [Rust](https://rustup.rs/) stable (edition 2024)
- Xcode สำหรับ build iOS และ build ไลบรารี Rust ที่แอปลิงก์
- Android Studio หรือ Android SDK พร้อม `cargo-ndk` สำหรับ build Android
- Python 3

Kotlin Toolchain ติดตั้งตัวเองผ่าน `./kotlin` ใน `asanee-ffi/app` ไม่ต้องติดตั้งแยก

### Rust core

```bash
cargo test
```

### แอปมือถือ

```bash
cd asanee-ffi
scripts/ffi.sh build          # build ไลบรารี Rust และ Kotlin bindings (ต้องใช้ macOS)
scripts/ffi.sh test           # cargo test แล้วรันเทสต์ Kotlin บน Android host JVM และ iOS simulator
scripts/ui-test.sh            # เทสต์ Compose UI บน iOS simulator

scripts/device.sh             # ติดตั้งลง iPhone ที่ต่ออยู่
scripts/android-device.sh     # ติดตั้งลงเครื่อง Android ที่ต่ออยู่
```

สคริปต์ติดตั้งจะลงแอปเป็น "Asanee Next" (`com.krittakrub.asanee.dev`) เพื่อให้อยู่คู่กับแอปเดิมโดยไม่แตะข้อมูลของแอปนั้น iPhone ต้องใส่ Apple Team ID ไว้ใน `asanee-ffi/.team` ส่วน Android เซ็นด้วยกุญแจที่ระบุใน `asanee-ffi/app/androidApp/keystore.properties` ทั้งสองไฟล์ไม่อยู่ใน git

## แจ้งบั๊ก

เปิด [issue](https://github.com/RightTechLab/Asanee/issues) พร้อมบอกรุ่นเครื่อง เวอร์ชันแอป และขั้นตอนที่ทำให้เกิดบั๊ก ห้ามโพสต์รหัสผ่าน token หรือกุญแจกระเป๋า

## ความเป็นส่วนตัว

Asanee ไม่เก็บข้อมูลของผู้ใช้ และไม่มีเซิร์ฟเวอร์ของตัวเอง อ่าน[นโยบายความเป็นส่วนตัว](PRIVACY.md)

## License

Asanee เผยแพร่ภายใต้ [MIT License](LICENSE) ส่วนฟอนต์ IBM Plex Sans Thai ในแอปอยู่ภายใต้ [SIL Open Font License](asanee-ffi/app/shared/FONTS-OFL.txt)
