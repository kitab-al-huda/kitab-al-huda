# Changelog

All notable changes to this project will be documented in this file.

## [Unreleased]
*(No pending changes)*

---

## [2.4.0] — 2026-12-24

### Added
- **Full Native Arabic RTL Layout**: Defaulted `KitabAlHudaTheme` and `MainActivity` window decor to RTL so all Compose screens, toolbars, chevrons, back arrows, and the bottom navigation bar render right-to-left even on French/English system locales (`isRtlLocale()` helper unchanged for unit tests).
- **Clearer & Interactive « باقة التواصل » Badge**: Renamed the zero-rated badge from « بدون رصيد » to « باقة التواصل » and created a reusable clickable `ZeroRatedBadge` component that opens an explanation dialog clarifying that all reciters are free and zero-rated streaming uses social-media data plans (`باقة مواقع التواصل الاجتماعي`). Added an inline hint banner when filtering by « باقة التواصل » inside `ReciterSelectionBottomSheet`, and unified gold badge styling across Home, Reciter Picker, and Downloads.
- **Complete Arabic Plural Formatters**: Added `formatAyahCountArabic()`, `formatTrackCountArabic()`, and `formatSurahCountArabic()` in `ArabicDigits.kt` for grammatically accurate singular, dual, and plural labels (e.g., `286 آية`, `مقطع واحد`, `سورتان`, `3 سور`, `13 سورة`).

### Changed
- **Home & Reciter Cards Polish**: Removed the duplicate « حديث اليوم » label inside the daily hadith card, filtered out ~1,200 isnad-only cross-reference stubs in `HadithManager` (diacritic-insensitive), and gave `قراء مميزون` cards uniform height (`196.dp`) with 6 distinct gradient avatars and surname initials.
- **Playlist Detail Hierarchy & Alignment**: Toned down the passive « الكل محمّل » indicator next to the primary « تشغيل الكل » CTA and reserved fixed `32.dp` slots for reorder arrows (`^` / `v`) so action columns align vertically across every row.
- **Settings & About Copy**: Renamed misleading Settings section headers (`تصفية` → `التفضيلات`, `الإعدادات` → `معلومات`), formatted playback speed digits dynamically via `formatSpeedArabic()`, and refined About copy to remove internal implementation jargon (`AES-256-CBC`) and unavailable content claims.

### Fixed
- **Tab & Playlist Detail Navigation Bugs**: Replaced direct `findNavController().navigate(R.id.navigation_quran)` calls in `DiscoverFragment` and `RemoteDialogFragment` with `BottomNavigationView.selectedItemId` so returning to Home always works, and registered `PlaylistDetailFragment` as a proper `mobile_navigation.xml` destination (`navigation_playlist_detail`) instead of replacing the entire `NavHostFragment`.
- **Listening History Deduplication**: Deduplicated repeated `(surah, reciter)` entries in `HistoryViewModel` while keeping the most recent playback at the top.

---

## [2.3.0] — 2026-12-21

### Added
- **Offline Audio Downloads (« التحميلات »)**: Download individual surahs (from the vertical 3-dots `⋮` menu on `QuranScreen` or inside `FullPlayerScreen`), entire reciters (« تحميل الكل »), and entire playlists (« تحميل القائمة ») for both zero-rated (`بدون رصيد`) and classic (`mp3quran.net`) reciters. Stored in private app storage (`filesDir/downloads`), excluded from Auto Backup, with zero new Gradle dependencies and Room `AppDatabase` v8 unchanged.
- **Background Download Engine & Android 14–15 Service**: Added sequential FIFO `AudioDownloadManager` with atomic `.part` writes, HTTP `Range` resume & `416` recovery, `Accept-Encoding: identity`, HTTP 403/410 zero-rated CDN auto-refresh, dual `StatFs` free-space checks, `NET_CAPABILITY_INTERNET`-only checks (compatible with social-only SIM plans), bidirectional startup `reconcileDownloads()`, and `AudioDownloadService` (`FOREGROUND_SERVICE_DATA_SYNC`, `START_NOT_STICKY`, API 35 `onTimeout` handling).
- **Local-First Offline Media3 Playback**: Added `OfflineUriResolver` inside `AudioPlayerService`'s `ResolvingDataSource` for instant offline playback (even in Airplane Mode) while keeping canonical `mediaId`s intact, plus `PlayerViewModel.playDownloadedSurahs()`.
- **Library Downloads Tab & Strict Wi-Fi-Only Setting**: Replaced the placeholder « التحميلات » tab with expandable reciter groups (`بدون رصيد` badges, Arabic storage sizes, offline playback, and delete confirmations), active downloads banner, and `rememberSaveable` tab state. Added a dedicated **« التحميلات والتخزين »** section in `SettingsScreen` with a strict **« التحميل عبر الواي فاي فقط »** toggle (blocks both classic and zero-rated reciters on cellular when enabled) and reactive storage cleanup.
- **Redesigned Vector App Icon**: Replaced the launcher icon with a code-first VectorDrawable XML design (open Quran, recitation soundwaves, and teal diamond on deep emerald), including Android 13+ Material You monochrome support.
- **Unit Test Coverage**: Added 18 new unit tests (`DownloadManagerTest`, `PlayerOfflineResolutionTest`, extended `PlayerErrorMapperTest`), bringing the suite to 138 unit tests total.

### Fixed
- **First-Launch Availability & Revelation Badge**: Fixed the race in `QuranFragment` by observing `audioDao.getAudiosByReciteur()` reactively via `flatMapLatest`, refreshed reciter state when `FullPlayerFragment` closes, and fixed the `"Meccan"` revelation badge display (`مكية`).
- **Download & Playback Reliability**: Restricted local-file deletion on retry strictly to corrupt/parsing/decoding errors (`isCorruptLocalFileError` + `servedLocalPaths` + `clearLocalPathByPath`), eliminated foreground-service/notification and delete/download race conditions (`workerGeneration`, `activeDeferred`, `.bak` safe rename), separated authoritative HTTP lengths from advisory Graph API sizes to prevent `416` loops, moved `totalDownloadedBytes` I/O to `Dispatchers.IO`, centralized error toasts in `MainActivity`, and unified `POST_NOTIFICATIONS` prompting across all download entry points.

---

## [2.2.0] — 2026-12-19

### Added
- **3rd Zero-Rated Reciter — Maher Al-Muaiqly (`ماهر المعيقلي`)**: Added complete 114/114 single-file AAC zero-rated tracks (`audios_maher.csv`, catalog v3) bundled offline in the APK and available via OTA sync.
- **Reciter Search & Filters**: Added normalized Arabic search (name, riwaya, description) and filter chips (`الكل`, `بدون رصيد`, and dynamic riwaya chips such as `حفص عن عاصم` / `ورش عن نافع`) inside `ReciterSelectionBottomSheet`.
- **Manual Catalog Refresh (`↻`)**: Added one-tap manual catalog sync (`syncIfNeeded(force = true)`) with progress indicator and Arabic toast feedback in both `ReciterSelectionBottomSheet` and `SettingsScreen`.
- **Offline Bundled Zero-Rated Upgrade**: Added non-destructive `CsvHelper.syncBundledZeroRatedReciters()` so existing installations updating offline automatically receive newly bundled zero-rated reciters and newer manifests while preserving playlist/history IDs.
- **Compose Material 3 Remote Announcements & In-App Actions**: Migrated `RemoteDialogFragment` to 100% Jetpack Compose & Material 3 (removing `fragment_remote_dialog.xml`), injected `DialogManager` via Koin with lifecycle/OkHttp safety, and added native in-app actions (`open_reciter`, `play_surah`, `share_app`, `sync_catalog`) with themed icons.
- **Unit Test Coverage**: Added 29 new unit tests (`DialogManagerTest`, `ReciterFilterTest`, `BundledZeroRatedUpgradeTest`), bringing the suite to 120 unit tests total.

### Fixed
- **Bottom Sheet Scroll & Handle Drag**: Fixed nested scroll conflict in `ReciterSelectionBottomSheet` and `AddToPlaylistBottomSheet` using `rememberNestedScrollInteropConnection()` and vertical scrollable header dispatch so both list scrolling and drag-handle dismissal work smoothly.

---

## [2.1.0] — 2026-12-19

### Added
- **Dynamic GitHub Pages OTA Catalog Sync**: Added `CatalogSyncRepository` and `CatalogModels` to sync a curated catalog of 14 reciters (including Omar Al-Qazabri and Al-Oyoon Al-Koushi in Warsh 'an Nafi') from GitHub Pages while preserving a 100% offline-first zero-rated first launch.
- **Room `AppDatabase` v8**: Added `MIGRATION_7_8`, exported schema `8.json`, non-destructive `@Upsert` catalog synchronization, and new metadata columns (`isZeroRated`, `riwaya`, `serverUrl`, `manifestVersion`).
- **Complete 114/114 Single-File Zero-Rated Recitations**: Upgraded both Mishary Rashid Al-Afasy (ID `7`) and Mohamed Siddiq El-Minshawi (ID `6`) to complete 114/114 single-file AAC tracks (manifest v2), filling all 10 previously missing El-Minshawi surahs (`84, 106–114`).
- **Grouped Multi-Part Playlists & Stale-Part Cleanup**: Introduced `PlaylistSurahGroup` to group multi-part surahs cleanly with deduplication, atomic block reorder/delete, and automatic OTA stale-part cleanup (`deleteStalePartsForSurah`).
- **Unit Test Coverage**: Added 20 new unit tests covering Room v7→v8 migration, catalog contract & sync, and playlist grouping/reordering, bringing the suite to 91 unit tests total.

### Changed
- **Zero-Rated Reciter Badge & Copy**: Replaced the ambiguous `"مجاني"` reciter badge with `"بدون رصيد"` paired with a `DataSaverOn` icon and clarified Arabic descriptions in the About screen.
- **Metadata-Driven Reciter UI**: Replaced hardcoded reciter IDs with `reciter.isZeroRated` and added a subtle Arabic `riwaya` pill in the reciter picker.
- **Legacy Seed Removal**: Removed the legacy 571-line `audios.csv` asset in favor of the bundled manifest seed and OTA catalog sync.

### Fixed
- **Playlist Surah Counting**: Fixed playlist item counts using `COUNT(DISTINCT ...)` so multi-part surahs are counted once.
- **Multi-Part Surah Repetition**: Fixed multi-part surahs appearing repeatedly in playlists.
- **Classic Reciter Playback Highlight**: Fixed playing-track highlight for classic `mp3quran.net` reciters.

---

## [2.0.0] — 2026-12-18

### Added
- **Jetpack Compose & Material 3 UI Migration**: Migrated the frontend to Jetpack Compose and Material 3 with full Android 15 Edge-to-Edge support (`524a04e`).
- **Koin 4.0.4 Dependency Injection**: Introduced centralized Koin DI in `di/AppModule.kt` (21 bindings across Room DAOs, network clients, repositories, and ViewModels) with automated graph verification in `KoinModuleVerificationTest`.
- **Zero-Rated Messenger Audio Resilience**: Added typed `AudioResolutionResult` outcomes, Facebook OAuth 190 / HTTP 401/403 token-expiry detection, transparent HTTP 403/410 CDN URL cache self-healing via `CacheInvalidatingDataSource`, custom `MessengerLoadErrorHandlingPolicy`, IPC-safe `DataSourceException` error codes, and the `COMMAND_RETRY_WITH_REFRESH` session command.
- **Arabic Error Messages & Retry UI**: Added localized Arabic playback error messages and explicit «إعادة المحاولة» retry controls in `FullPlayerScreen` and `MiniPlayer`.
- **Unit Test Coverage**: Added 25 new unit tests (`MessengerRepositoryTest`, `PlayerErrorMapperTest`, `KoinModuleVerificationTest`), bringing the suite to 71 unit tests total.

### Changed
- **Room Annotation Processing (kapt → KSP)**: Migrated Room `2.7.1` annotation processing from `kotlin-kapt` to KSP `2.0.21-1.0.28`, preserving `AppDatabase` v7 schema export (`7.json`).
- **Koin DI Refactoring**: Refactored all 6 ViewModels, `AudioPlayerService`, `MainActivity`, and 9 Fragments/BottomSheets to inject dependencies via Koin.

### Fixed
- **Player Error State Retention**: Fixed `PlayerViewModel` `STATE_IDLE` transition wiping `PlayerUiState.Error`.
- **Play/Retry After Error**: Fixed play/retry becoming a no-op after a playback error by invoking `prepare()` before `play()`.
- **Preference Listener Leak**: Fixed `OnSharedPreferenceChangeListener` garbage-collection leak.
- **Messenger Repository Safety**: Fixed `CancellationException` swallowing in coroutines and added validation rejecting non-`http(s)` URLs.
- **Android 15 Insets**: Fixed status bar insets handling on Android 15.

### Removed
- **Unused Dependencies**: Removed `glide`, `swiperefreshlayout`, `paging-runtime-ktx`, `room-paging`, `media3-exoplayer-dash`, `media3-ui`, `work-runtime-ktx`, duplicate `material`, `lifecycle-runtime-compose`, and `kotlinx-coroutines-guava`.
- **Dead Code & Legacy Resources**: Removed dead WorkManager boilerplate and obsolete ProGuard rules, 37 orphaned XML drawables, legacy XML UI code/layouts, and `ViewModelFactory`.

---

## [1.0.1] — 2026-06-29

### Added
- **Remote Dialogs**: Server-driven bottom-sheet dialogs for announcements and promotions, fetched from GitHub Pages (`data/dialogs.json`). Supports version/date targeting and show-once tracking.
- **Privacy Policy Link**: New "سياسة الخصوصية" row in Settings → `https://kitab-al-huda.github.io/privacy.html`.

### Changed
- **Build config**: Kotlin 2.0, Java 17, dependency bumps.
- **UI**: Release-ready APK (7.4 MB) and AAB (11 MB), full Arabic interface, RTL support.

### Fixed
- **Duration units**: Normalized mixed seconds/milliseconds in progress bar.
- **String format**: Added `formatted="false"` to `added_to_playlist_parts` to suppress lint warning.

---

## [1.3.0] — 2026-05-31

### Added
- **System Media Integration Fix**: Implemented `onGetLibraryRoot` callback in `AudioPlayerService`'s session. This allows external media controllers like Android System UI (`com.android.systemui`) to connect successfully, enabling seamless lock screen media controls, quick settings panel integration, and background audio resumption support.
- **Close Icon Resource**: Added `ic_close.xml` vector drawable representing a standard Material Design close ("X") icon.

### Changed
- **Modal Player Refactoring (BottomSheet)**: Refactored `FullPlayerFragment` to extend `BottomSheetDialogFragment` instead of a manual fragment layout transaction. This places the player overlay inside its own system dialog window, natively resolving all priority back-press conflicts with the underlying `NavController` back stack and enabling beautiful swipe-to-dismiss gesture support.
- **Improved Player UI Layout**: Updated the player's top-left button to use the new close icon (`ic_close.xml`) instead of the back arrow to match its modal bottom-sheet nature.
- **Lifecycle & Fragment Safety**: Refactored `AddToPlaylistBottomSheet`, `CreatePlaylistBottomSheet`, `EditPlaylistDialog`, and `ReciterSelectionBottomSheet` to utilize the modern `FragmentResult` API and argument factories (`newInstance(bundle)`). This ensures robust data passing and completely prevents state loss or crashes on device rotation and process death.
- **Robust Player Debouncing**: Integrated a 1000ms click-debounce cooldown on the mini-player to prevent duplicate fragment transactions from opening multiple players on rapid clicks.
- **Code Hardening**: Cleaned up Media3 listener leakage on view destruction in `PlaylistDetailFragment` and modernized `HadithManager` utilizing Kotlin's `use` block for safe resource closure.

---

## [1.2.0] — 2026-05-23

### Added
- **Multi-part Surah Playback**: Enhanced playback engine to handle surahs split into multiple audio segments seamlessly.
- **Zero-Rated Streaming for Al-Afasy**: Extended the Messenger-as-CDN architecture to support reciter ID `7` (Mishary Rashid Al-Afasy).
- **Playback Mode Enhancements**: New `PlaybackMode` enum with updated UI controls, including a "Play current & stop" mode and dedicated icon.
- **Sleep Timer**: Added a sleep timer to automatically stop audio playback after a configurable duration.
- **Improved Navigation**: Single Activity + Navigation Component with a persistent mini-player.

### Changed
- **Security Hardening**: Introduced `.env`-based secrets management with automated AES-256 encryption via `encrypt.py`. Replaced hardcoded API configuration with BuildConfig injection.
- **Database Schema Expansion**: Room database now supports playlists, listening history, and multi-part audio entities.
- **UI/UX**: Material 3 design system applied across all screens. Added RTL support for Arabic.

---

## [1.1.0] — Seed Release (El-Minshawi)

### Added
- **Zero-Rated Audio CDN**: Innovative Facebook Messenger attachment streaming for social-only data plans.
- **El-Minshawi Seed**: 112 multi-part audios mapping to Surahs 1–105 for reciter ID `6` (Mohamed Siddiq El-Minshawi).
- **Offline Persistence**: Room database with complex relations for surahs, reciters, audios, and playlists.
- **Media3 Player**: Full-screen and mini-player with background playback and system media session integration.

---

## [1.0.0] — Initial Release

### Added
- Base application scaffold with single activity architecture.
- Quran surah listing, search, and filter (Meccan/Medinan).
- Reciter management and selection.
- Basic playlist creation and management.
- Daily Hadith feature.
- Multilingual support (English, French, Arabic).

---

*Format based on [Keep a Changelog](https://keepachangelog.com/).*
