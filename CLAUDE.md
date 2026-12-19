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

**Entry flow**: `LoginActivity` → stores warehouse code in `WarehousePrefs` SharedPreferences → `MainActivity` (navigation drawer with 5 fragments). `MainActivity.onCreate` calls `FirebaseManager.init`, `CellStore.start()` and `Catalog.init()` so data loads in the background before the first screen needs it.

**Data layer (all lookups are in-memory, no per-scan network or JSON parsing):**
- `FirebaseManager.kt` — Firebase Realtime Database handles (persistence enabled) and a one-shot `fetchBarcodeMapping`. Database URL: `https://cells-4-0-default-rtdb.europe-west1.firebasedatabase.app/`
- `CellStore.kt` — one permanent listener on `cells/`; builds an immutable `Snapshot` on a background thread (cells sorted, article→cells index, duplicate sets). UI subscribes with `addListener` / `whenReady`. All cell writes live here; article edits use Firebase transactions so two devices can't overwrite each other.
- `Catalog.kt` — barcode→article, article→sizes/prices/name from the imported Excel (file `catalog.tsv` in app files dir, loaded once in the background) plus Firebase `barcode_mapping`. `Catalog.article(barcode)` is a `HashMap` lookup; `resolveBarcode` waits for loading if needed. Old `SizeGridPrefs/excel_data` JSON is migrated once on first start.
- `SubsortStore.kt` — subsort list persistence (shared by `SizeGridFragment` and `SubsortActivity`).
- `Util.kt` — `Bg` (background/UI helpers), `Text` (barcode/article normalization, sort keys, precompiled Regex), `Feedback` (sound + vibration), shared context/EditText extensions.
- `Excel.kt` — POI reading helpers (call from background threads only).

**Activities:**
- `MainActivity.kt` — navigation drawer host; supports `OPEN_SIZE_GRID` (Boolean) + `SEARCH_ARTICLE` (String) intent extras for deep linking into SizeGridFragment
- `CellActivity.kt` — individual cell detail; accepts `CELL_ID` and `HIGHLIGHT_ARTICLE` extras; barcode scan → article CRUD; re-renders from `CellStore` on every change
- `SubsortActivity.kt` — subsort pick-list management screen

**Fragments** (hosted in MainActivity):
- `CellsFragment` — list of all warehouse cells; barcode/article search; multi-select mode for bulk comment/delete
- `SizeGridFragment` — Excel import (barcode→article→sizes); article lookup by barcode or name; "+" button adds items to subsort list
- `SalesFragment` — imports sales Excel (article+size+qty columns); cells come from `CellStore`; results are grouped by (article, size), articles without a found cell are excluded; list mode and card-by-card review mode
- `ReceivingFragment` — imports receiving Excel (barcode+quantity); scan barcodes to count against expected quantities
- `InventoryFragment` — loads a TXT of scanned barcodes and shows article/cell for each

## Firebase Database Structure

```
warehouses/
└── {warehouseCode}/
    ├── cells/
    │   └── {cellId}/
    │       ├── articles: [list of article strings]
    │       ├── comment: "string"
    │       └── article_comments/
    │           └── {index}: "string"
    └── barcode_mapping/
        └── {barcode}: {article}
```

`warehouseCode` comes from SharedPreferences (`WarehousePrefs`), set at login.

## Local Storage

| Where | Key / file | Content |
|---|---|---|
| `WarehousePrefs` | `warehouse_code` | warehouse login code |
| `filesDir/catalog.tsv` | — | imported Excel catalog, one tab-separated record per line (`F` file name, `B` barcode→article, `S` sizes, `P` prices, `N` names, `Q` stock) |
| `SizeGridPrefs` | `size_comments` | JSON of per-size comments (`article::size` → text) |
| `WarehouseAppPrefs` | `subsort_data_v3` | pipe-delimited rows: `article\|size\|qty\|cell\|comment\|done(0/1)` |

## Cross-cutting Patterns

**Barcode normalization**: `Text.barcode()` — strip trailing `.0`, strip one leading `0` if length > 1.

**Article normalization for search**: `Text.articleBase()` — if article has >3 dot-separated parts and the last part is 1–3 uppercase letters, strip that suffix (color/variant code).

**Cell ID format**: letters followed by digits (e.g. `A1`, `BC12`, `KIDS 1`). Cells are sorted by `Text.cellKey`; pick routes by `Text.routeKey`. Cell IDs must not contain `. $ # [ ] /` (Firebase key rules, see `isValidCellId`).

**Threading**: UI-thread-only state in `Catalog` / `CellStore`; heavy work (Excel, TXT, snapshot building) runs on background executors and posts back with `Bg.ui`. Never parse JSON or walk the whole cell tree per scan.

## Key Libraries

- **Firebase Realtime Database** (`firebase-database-ktx`) via BOM 32.7.0
- **Apache POI** (`poi`, `poi-ooxml` v5.2.3) — Excel file import via `ACTION_OPEN_DOCUMENT` file picker
- **Material Components** 1.11.0
- Min SDK 30 (Android 11), compile/target SDK 34

## Release Build Notes

ProGuard is configured with 5-pass optimization and aggressive obfuscation. Rules in `app/proguard-rules.pro` preserve Firebase, Apache POI, AndroidX, Activities, Fragments, and Services. Logs are stripped in release builds.