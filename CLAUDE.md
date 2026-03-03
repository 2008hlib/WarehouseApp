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

**Key singletons:**
- `FirebaseManager.kt` — all Firebase Realtime Database access. Initialized via `FirebaseManager.init(context)` in `MainActivity.onCreate`. Database URL: `https://cells-4-0-default-rtdb.europe-west1.firebasedatabase.app/`
- `GoogleSheetsSync.kt` — polls a public Google Sheets CSV every 30 seconds for article→cell mapping. Started/stopped in `MainActivity.onCreate`/`onDestroy`. Provides `getCellForArticle(article)` and supports listeners for real-time updates. Fragments register listeners in `onViewCreated` and remove them in `onDestroyView`.

**Activities:**
- `MainActivity.kt` — navigation drawer host; supports `OPEN_SIZE_GRID` (Boolean) + `SEARCH_ARTICLE` (String) intent extras for deep linking into SizeGridFragment
- `CellActivity.kt` — individual cell detail; accepts `CELL_ID` (String) and `HIGHLIGHT_ARTICLE` (String) intent extras; barcode scan → article CRUD
- `SubsortActivity.kt` — subsort pick-list management screen

**Fragments** (hosted in MainActivity):
- `CellsFragment` — paginated list of all warehouse cells; barcode/article search; multi-select mode for bulk comment/delete
- `SizeGridFragment` — Excel import (barcode→article→sizes); article lookup by barcode or name; Bing image search; "+" button adds items to subsort list
- `SalesFragment` — imports sales Excel (article+size columns); cell lookup via **Google Sheets only** (not Firebase); results are grouped by (article, size) with a count, articles without a found cell are excluded; two modes: list (article/size/count/cell columns) and card-by-card review (prev/next navigation + "Знайдено" to mark done); card shows full size grid from `SizeGridPrefs`; Bing images
- `ReceivingFragment` — imports receiving Excel (barcode+quantity); scan barcodes to count against expected quantities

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

## Local Storage (SharedPreferences)

| Prefs name | Key | Content |
|---|---|---|
| `WarehousePrefs` | `warehouse_code` | warehouse login code |
| `SizeGridPrefs` | `excel_data` | JSON with `barcodeToArticle` and `articleToSizes` maps |
| `SizeGridPrefs` | `excel_file_name` | last loaded Excel filename |
| `WarehouseAppPrefs` | `subsort_data_v3` | pipe-delimited rows: `article\|size\|qty\|cell\|comment\|done(0/1)` |

## Cross-cutting Patterns

**Barcode normalization** (duplicated in each class): strip trailing `.0`, strip leading `0` if length > 1.

**Article normalization for search** (`normalizeArticleForSearch`, duplicated in each class): if article has >3 dot-separated parts and the last part is 1–3 uppercase letters, strip that suffix (color/variant code).

**Cell ID format**: letters followed by digits (e.g. `A1`, `BC12`). Cells are sorted by extracting letters and numbers separately.

**Image loading**: Bing image search (`/images/async`) is scraped via HTTP on a background thread; URLs cached in a 20-entry LRU `LinkedHashMap`; images loaded with Glide. Used in `SizeGridFragment` and `SalesFragment`.

## Key Libraries

- **Firebase Realtime Database** (`firebase-database-ktx`) via BOM 32.7.0
- **Apache POI** (`poi`, `poi-ooxml` v5.2.3) — Excel file import via `ACTION_OPEN_DOCUMENT` file picker
- **Glide** — image loading for Bing image results
- **Material Components** 1.11.0
- Min SDK 30 (Android 11), compile/target SDK 34

## Release Build Notes

ProGuard is configured with 5-pass optimization and aggressive obfuscation. Rules in `app/proguard-rules.pro` preserve Firebase, Apache POI, AndroidX, Activities, Fragments, and Services. Logs are stripped in release builds.