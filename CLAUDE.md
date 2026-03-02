# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Build Commands

```bash
# Build debug APK
./gradlew assembleDebug

# Build release APK (minified + obfuscated)
./gradlew assembleRelease

# Run unit tests
./gradlew test

# Run instrumented tests (requires connected device/emulator)
./gradlew connectedAndroidTest

# Install debug build to connected device
./gradlew installDebug
```

## Architecture

Single-module Android app (Kotlin) using traditional Activity/Fragment architecture — no MVVM/MVI. Business logic lives directly in UI components.

**Entry flow**: `LoginActivity` → stores warehouse code in `WarehousePrefs` SharedPreferences → `MainActivity` (navigation drawer with 4 fragments).

**Key files:**
- `FirebaseManager.kt` — Kotlin `object` singleton; all Firebase Realtime Database access goes through here. Database URL: `https://cells-4-0-default-rtdb.europe-west1.firebasedatabase.app/`
- `MainActivity.kt` — navigation drawer host; initializes FirebaseManager; supports `OPEN_SIZE_GRID` intent extra for deep linking
- `CellActivity.kt` — individual cell detail screen (article list, barcode scan, CRUD)
- `SubsortActivity.kt` — subsort operations screen

**Fragments** (hosted in MainActivity): `CellsFragment`, `SizeGridFragment`, `SalesFragment`, `ReceivingFragment`

## Firebase Database Structure

```
warehouses/
└── {warehouseCode}/
    ├── cells/
    │   └── {cellId}/
    │       └── articles: [list of article strings]
    └── barcode_mapping/
        └── {barcode}: {article}
```

`warehouseCode` comes from SharedPreferences (`WarehousePrefs`), set at login.

## Local Storage (SharedPreferences)

- `WarehousePrefs` — warehouse code, cell comments
- `SizeGridPrefs` — Excel/size-grid data, subsort data
- `WarehouseAppPrefs` — subsort tracking state

## Key Libraries

- **Firebase Realtime Database** (`firebase-database-ktx`) via BOM 32.7.0
- **Apache POI** (`poi`, `poi-ooxml` v5.2.3) — Excel file import via `ACTION_OPEN_DOCUMENT` file picker
- **Material Components** 1.11.0
- Min SDK 30 (Android 11), compile/target SDK 34

## Release Build Notes

ProGuard is configured with 5-pass optimization and aggressive obfuscation. Rules in `app/proguard-rules.pro` preserve Firebase, Apache POI, AndroidX, Activities, Fragments, and Services. Logs are stripped in release builds.