# 06 · Reverse-engineering notes

## Method

- **Scope.** Static analysis only of two APK sets pulled from a USB-connected Pixel with `adb shell pm path` and `adb pull`. No UI input was sent to the device, no app was launched, no network API was called, nothing from the APKs was executed, and no protection was bypassed.
- **Tools.** `aapt2` (badging, permissions, xmltree, resources) from Android build-tools 37.0.0, `dexdump` (class/field listing, and targeted disassembly of two Fold dex files to read WorkManager call sites), `unzip`, `strings`, `shasum`, and small Python scripts (run with `-I`) that read the dex string/class tables and the Hermes bytecode string table. The REA MCP server was not connected and jadx/apktool were not installed, so there is no decompiled source: everything below is from manifests, resource tables, dex string/class/field names, file listings and the JS bundle's string table.
- **Consequences of that method.** Control flow was not read. A string or class being present shows the capability is compiled in, not that it runs for every user. Numeric constants (timeouts, type sizes) are mostly invisible. Both apps are R8-minified; Fold keeps many first-party class names, BuyHatke's native layer is heavily renamed.
- **Secrets.** Where a credential-like value was seen it is noted as "secret present, not recorded" with its type. No user data was read (only APKs were pulled, not app data).

| App | Package | Version | base.apk sha256 | Splits pulled |
|---|---|---|---|---|
| Fold | `money.fold.marble` | v1.11.80 (versionCode 1345) | `5e1e724fbdd6896569b613d489535947db3d064dc282a52d75fd04d41e088648` | base, `config.arm64_v8a`, `config.en`, `config.xxhdpi` |
| BuyHatke | `com.buyhatke.assistant` | 8.0.9 (versionCode 779) | `9fbe3d2f97733c9f324350332d8bdf7945b301f4285fd0af27f792f2118869bd` | base, `config.arm64_v8a`, `config.en`, `config.xxhdpi` |

Other split hashes — Fold: arm64 `29ccd9a9…da814b`, en `f36f5159…dfc6a`, xxhdpi `5ebac2e5…bc27`. BuyHatke: arm64 `8848d336…31dc`, en `5d6d66fb…d63e`, xxhdpi `69a4ae19…7d7c`.

---

## Fold (`money.fold.marble`)

### 1. Framework

- **Implementation evidence (from binary):** Native Kotlin with Jetpack Compose. No `libflutter.so`, no `libhermes`, no JS bundle. Evidence: five dex files (`classes.dex`…`classes5.dex`, ~48 MB), ~1,990 `androidx/compose/foundation` and ~914 `androidx/compose/material3` classes, `META-INF/org.jetbrains.compose.ui_ui-backhandler.version`, provider `org.jetbrains.compose.resources.AndroidContextProvider` (manifest).
- **Implementation evidence (from binary):** A Kotlin Multiplatform shared module exists: package `money/fold/shared/*` (network, database, utils) alongside `money/fold/core/*` and `money/fold/marble/*`; SQLDelight (`app/cash/sqldelight`), Ktor client and `co/touchlab/stately` are present (dex class list).
- **Implementation evidence (from binary):** minSdk 29, targetSdk 36, compileSdk 36 (`aapt2 dump badging`). Application class `money.fold.marble.MarbleApp`; `allowBackup=false`; a network security config that disables cleartext and adds a bundled CA (`res/raw/geotrust_tls_rsa_ca_g1`) as an extra trust anchor for one domain (`res/xml/network_security_config.xml`).
- **Implementation evidence (from binary):** Native libs are only AndroidX helpers: `libdatastore_shared_counter.so`, `libandroidx.graphics.path.so`, `libimage_processing_util_jni.so`, `libsurface_util_jni.so` (`split_config.arm64_v8a.apk`). No first-party native code.
- **Implementation evidence (from binary):** Architecture pattern is MVVM/MVI with DI: Hilt (`META-INF/com.google.dagger_hilt-android.version`), a small Koin footprint (`org/koin/core`, 16 classes — likely the shared module), Orbit MVI (`org/orbitmvi/orbit`), and packages `…/viewmodel/*`, `…/data/repositories`, `…/domain/usecase`, `…/ui/screen/*`, `…/features/*`.

### 2. Third-party libraries / SDKs

All from dex package names unless stated.

- **Networking:** Ktor client incl. websockets (`io/ktor/client`, `io/ktor/websocket`), OkHttp + logging interceptor (`META-INF/okhttp.kotlin_module`), kotlinx.serialization JSON, Gson, Google HTTP/Auth client libs (`META-INF/native-image/com.google.auth/…`).
- **Database / storage:** Room (`androidx/room`, generated `FoldLocalDatabase_Impl`, `FoldUserDatabase_Impl`), SQLDelight (`app/cash/sqldelight`, used for PPF tables), DataStore Preferences (`androidx/datastore/preferences`), Paging 3 (`androidx/room/paging`, `androidx/paging/compose`).
- **Account Aggregator:** Finvu Android SDK (`com/finvu/android`, 440 classes).
- **Analytics / attribution:** Amplitude (`com/amplitude/android`), Firebase Analytics, Performance, Remote Config and A/B testing (manifest `ComponentDiscoveryService` registrars), Linkrunner (`io/linkrunner/sdk`), Facebook app id passed to Linkrunner (manifest meta-data; secret present, not recorded — third-party app identifier).
- **Crash:** Firebase Crashlytics and Sentry (manifest meta-data `io.sentry.*`, traces sample rate 0.2; secret present, not recorded — crash-reporting DSN).
- **Auth:** AndroidX Credentials + Play Services identity (`androidx/credentials/playservices`), Google Sign-In (`SignInHubActivity`), SMS Retriever/consent (`play-services-auth-api-phone.properties`), Biometric (`USE_BIOMETRIC`), FIDO.
- **Payments / subscription:** RevenueCat (`com/revenuecat/purchases`, 1,919 classes) over Play Billing 8.0.0 (manifest meta-data). Bill payment is BBPS via API paths (see §4), not a payment SDK.
- **Charts:** Vico (`com/patrykandpatrick/vico`), MPAndroidChart (`com/github/mikephil`), plus first-party `money/fold/core/chart` and `FoldLineChart.kt`.
- **ML / vision:** ML Kit barcode, OCR and document scanner (manifest `com.google.mlkit.vision.DEPENDENCIES = barcode,ocr`; `GmsDocumentScanningDelegateActivity`), CameraX. No bundled model files (`.tflite`/`.onnx` absent from the file list).
- **Documents:** PdfBox-Android (`com/tom_roush/pdfbox`, assets under `assets/com/tom_roush/`), Bouquet PDF viewer (`com/rizzi/bouquet`), BouncyCastle.
- **Support:** Zendesk Support, Guide, Answer Bot and Classic Messaging (manifest activities).
- **UI:** Lottie, Haze blur (`dev/chrisbanes/haze`), Compose Unstyled (`com/composables/core`), Accompanist, Markdown renderer (`com/mikepenz/markdown`), reorderable lists, wheel picker, compose calendar, image cropper, Picasso, AndroidSVG, Media3/ExoPlayer, Glance app widgets.

### 3. Manifest

**Permissions (all declared):** `INTERNET`, `ACCESS_NETWORK_STATE`, `VIBRATE`, `CAMERA`, `POST_NOTIFICATIONS`, `READ_CONTACTS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`, `USE_BIOMETRIC`, `USE_FINGERPRINT`, `com.android.vending.BILLING`, `com.google.android.c2dm.permission.RECEIVE`, install-referrer bind permission, `ACCESS_ADSERVICES_ATTRIBUTION`, `ACCESS_ADSERVICES_AD_ID`, and the app's own `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`.

- **Implementation evidence (from binary):** **Flagged present:** `READ_CONTACTS`. **Flagged absent:** `READ_SMS`, `RECEIVE_SMS`, any `NotificationListenerService`, any `AccessibilityService`, `QUERY_ALL_PACKAGES` (`aapt2 dump permissions`; no such `<service>` in the manifest).
- **Implementation evidence (from binary):** Gmail scope `gmail.readonly` is requested in code, not the manifest (dex string; see §4).
- **Implementation evidence (from binary):** `<queries>` lists Custom Tabs, image capture, document pickers, Play Billing, and four named packages (a payments app and three Meta apps).

**Activities.** `SplashActivity` (exported; behind five launcher `activity-alias` entries for alternate icons: `_original`, `_fold_plus`, `_fold_believer`, `_nebula`, `_anarchy`), `DashboardActivity`, `OnBoardingActivity`, `LoginFlowActivity`, `ConsentActivity`, `AccountsManagementActivity`, `DeleteUserActivity`, `TipsDetailScreen`, `MaintenanceActivity`, `ServerUnavailableActivity`, `FaqActivity`, three Glance widget config activities (total balance, bank balance, credit card), plus SDK activities (Zendesk, RevenueCat, Play Billing, Google Sign-In, ML Kit scanner, OSS licences).

**Deep links (on `SplashActivity`).** App Links (`autoVerify`) for three https hosts — an attribution short-link host and two first-party short-link hosts — and a custom scheme `marble://`.

**Services.** `money.fold.marble.service.FoldFirebaseMessagingService` (not exported), WorkManager `SystemJobService`/`SystemForegroundService`, `androidx.room.MultiInstanceInvalidationService`, Glance `GlanceRemoteViewsService`, Firebase/GMS/ML Kit/datatransport discovery services, Google Sign-In `RevocationBoundService`.

**Receivers.** Six Glance widget receivers, all exported as widgets must be: `MultiShortcutWidgetReceiver`, `NextRefreshWidgetReceiver`, `TotalBalanceWidgetReceiver`, `BankBalanceWidgetReceiver`, `CreditCardWidgetReceiver`, `SpentSummaryWidgetReceiver`. Plus WorkManager receivers (the `RescheduleReceiver` holds the `BOOT_COMPLETED` filter), `FirebaseInstanceIdReceiver`, Zendesk deep-link receiver, profile installer.

**Providers.** `androidx.startup.InitializationProvider` (initialises `money.fold.shared.common.ApplicationContextInitializer`; WorkManager's default initializer is *not* listed, so WorkManager is configured manually, consistent with Hilt workers), `FileProvider`, Zendesk, Firebase, ML Kit, Picasso, Compose resources.

**Exported components worth noting.**
- **Implementation evidence (from binary):** `money.fold.marble.baseui.demo.SnippetTestActivity` is `exported=true` with no intent filter, and `androidx.compose.ui.tooling.PreviewActivity` is also exported. Both look like debug/demo surfaces left in a release build (manifest).

### 4. Account Aggregator, email, bureau and other data sources

- **Implementation evidence (from binary):** **Finvu is the AA.** First-party wrapper `money/fold/marble/aa/finvu/FinvuAccountAggregator` over the vendor SDK `com/finvu/android`; strings "Connect using Finvu", "Create your Finvu PIN", `@finvu` handle suffix; API path shapes `/aa/finvu/consents/…` and `/consent/finvu/otp`; DTOs `ConsentHandleRequest`, `ConsentHandleStatusResponse`, `GenerateFinvuConsentHandleRequest`.
- **Implementation evidence (from binary):** The AA abstraction is provider-neutral on paper (`money/fold/marble/aa/AccountAggregatorError`, `AuthenticationFactor {DEVICE_BINDING, OTP, PIN, SNA}`, `ConsentHandleStatus {ACCEPT, FAILED, READY}`, `PINRecoveryMethod`) but Finvu is the only implementation package. No strings for OneMoney, Anumati, Saafe or Setu-AA.
- **Implementation evidence (from binary):** A second AA path string `aa/CAMS/consents/` exists alongside user copy about connecting "through CAMS", so a CAMS-branded consent route is at least referenced.
- **Implementation evidence (from binary):** Finvu flow steps are visible as enum `FinvuRequestType`: login OTP → discover → bank-account OTP/verify (linking) → consent request details → account consent → consent-handle status → revoke/logout. The SDK talks over a websocket (path suffixes `/consentapi`, `/consentapiv2`). Device binding and Silent Network Authentication are supported (`FINVU_DEVICE_BINDING…` string, `res/xml/finvu_silent_network_authentication_network_security_config.xml`).
- **Implementation evidence (from binary):** FI types requested: `FIType {DEPOSIT, EQUITIES, ETF, NPS}`. FIP health is modelled: `FIPStatus {ACTIVE, INACTIVE}`, `FIPSuccessProbability {BAD, GOOD, VERY_GOOD}`.
- **Implementation evidence (from binary):** **Data pulls are server-scheduled.** `DataPullStatus {PENDING, READY_FOR_PULL, PROCESSING, COMPLETED, FAILED, EXPIRED, TIMEOUT, TIMEOUT_INTERNAL}`, `DataPullWindow {MORNING, NOON, EVENING, NIGHT, SLEEP}`, `RefreshStatus {QUEUED, MANUALLY_QUEUED, DONE}`, tables `data_pull`, `next_data_pull`, `last_data_pull`, `refresh_stats`, `refresh_window`, and paths `/possible-data-pull-windows`, `/transactions/refresh`, `/consent/renew`, `/consents/expired`.
- **Implementation evidence (from binary):** **Gmail (credit cards).** `money/fold/core/googleauthorization/GmailAuthorizationManager`, scope string `…/auth/gmail.readonly`, DTO `GoogleOAuthRequest(authCode=…)`, state `Authorized(serverAuthCode=…)`, path `/oauth/google`, table `oauth_tokens (uuid, email, isValid, status)`. Copy says only Gmail is supported and up to five Gmail accounts can be linked; there is also an auto-forwarding help link for other providers.
- **Implementation evidence (from binary):** Statement handling: path `/statement_pdf_password`, table `cc_statement_passwords`, tables `parsers`, `card_types`, `credit_card_parsers`, and a `parser_fields` table whose columns are named after statement-PDF and transaction-email fields (e.g. `statementPdfTotalDues`, `statementTransactionNarrations`, `transactionEmailMerchant`). A `DROP TABLE IF EXISTS parser_fields` also exists.
- **Implementation evidence (from binary):** **SMS parsing: none.** No SMS permissions; the only SMS code is OTP auto-read (`play-services-auth-api-phone`, "Error while receiving SMS message").
- **Implementation evidence (from binary):** **Notification reading: none.** No listener service.
- **Implementation evidence (from binary):** **Mutual funds: MF Central.** `InvestmentsRepository.sendMFCentralOTP / verifyMFCentralOTP`, `MFCentralSessionStatus`, `MFCentralWebView`, table `mfc_refresh_status`; path `/dashboard/profile/ca/all-cas` and DTO `AllCAsResponse` (consolidated account statements). Tables `mf_schemes`, `mf_transactions` (with `amfiCode`, `folioId`), `xirr`.
- **Implementation evidence (from binary):** **Credit bureau.** `CreditBureauRepository`, paths `/cb/score`, `/cb/bureaus`, `/cb/accounts`, table `credit_bureau_loan_accounts`, consent copy naming Equifax, a CIBIL refresh flow gated behind the paid tier ("CIBIL connection" in Fold Plus copy), and a `CRIF` string. Large feature package `feature/cc/score` (599 classes).
- **Implementation evidence (from binary):** **BBPS / Bharat Connect.** Paths `/bbps/bill-payment`, `/bbps/transactions`, `/bbps/disputes`; columns `is_bbps_transaction`, `bbps_transactionId`, `bbps_refId` on `transaction_v3`; `settings_bills.bbpsCategoriesOrder`; icons `BBPSElectricity/Fastag/Gas/Rent/Water`; copy referencing Bharat Connect; a `.setu.co` domain suffix string.
- **Implementation evidence (from binary):** **MCP.** `lab_settings.enableMcp`, `YouViewModel.updateEnableMcp`, path `profile/mcp`, Lottie `res/raw/mcp_chatosaurus`, and consent copy describing Fold MCP as an experimental beta bundled with Fold Plus that exposes the user's finance data to their AI tools.
- **Implementation evidence (from binary):** **In-app AI chat ("Radar").** `feature/chat`, paths `/chat/threads`, `/radar/briefs`, `/radar/token`, `lab_settings.enableRadarChat`.
- **Implementation evidence (from binary):** **Other instruments.** EPF (`features/epf`, `/epf/session`, `epf_summary_cache`), PPF (SQLDelight tables), NPS (`nps_*` tables), FDs, demat (brokers, ISINs, holdings), insurance (document upload + OCR), manual instruments and cash-on-hand.
- **Implementation evidence (from binary):** **Contacts.** `READ_CONTACTS` maps to `features/spaces/invitecontacts` and `ui/screen/contacts` (shared "Spaces" and tagging a transaction to a contact).

### 5. Background work

- **Implementation evidence (from binary):** WorkManager workers (class list, superclass `CoroutineWorker`): `core/jobs/workers/BankStatementDownloadWorker`, `BankDetailsDownloadWorker`, `OneTimeScheduledNotificationWorker`, `ui/widgets/NextRefreshFetchWorker`, `ui/widgets/NextRefreshUpdateUiWorker`, and the vendor `io/linkrunner/sdk/work/ApiWorker`.
- **Implementation evidence (from binary):** Schedule constants read from disassembly of the enqueue sites: `NextRefreshUpdateUiWorker` is a periodic request built from `Duration.ofMinutes(15)` in the widget receiver's `onEnabled`; `NextRefreshFetchWorker` is unique one-time work named `fetchNextRefresh` with `ExistingWorkPolicy.REPLACE` and an initial delay computed as "now → server-supplied next refresh instant"; `OneTimeScheduledNotificationWorker` is enqueued with a 15-minute delay and `NetworkType.CONNECTED` after an OTP rate-limit ("We will remind you in 15 minutes").
- **Implementation evidence (from binary):** FCM: `FoldFirebaseMessagingService`. Notification channels: `Fold_Data_Pull_Notification_Channel`, `Fold_CC_Notification_Channel`, `Fold_Important_Notification_Channel`, `Fold_Preview_Notification_Channel` (dex strings).
- **Implementation evidence (from binary):** Boot: only WorkManager's `RescheduleReceiver`. No first-party boot receiver, no sync adapter, no first-party AlarmManager use found.
- **Implementation evidence (from binary):** `FOREGROUND_SERVICE_DATA_SYNC` is declared, but the only foreground service in the manifest is WorkManager's `SystemForegroundService`. A class `core/jobs/services/PollCCTnxForSummaryNotificationService` (extends `Service`) exists in dex but is not declared in the manifest.
- **Implementation evidence (from binary):** Six home-screen widgets (Glance) with their own settings tables (`settings_bank_balance`, `settings_spending_summary`, `settings_cash_flow`, …).

### 6. Local storage and data model

- **Implementation evidence (from binary):** Two Room databases, `fold_local_database` and `fold_user_database` (dex strings; classes `FoldLocalDatabase`, `FoldUserDatabase`). SQLDelight holds `ppf_account`, `ppf_provider`, `ppf_transaction`. Preferences DataStore via `money/fold/core/datastore/UserDataStore` (feature flags and "has seen" markers).
- **Implementation evidence (from binary):** Many `_new_*` tables, `*_v3` tables and `ALTER TABLE … ADD COLUMN` strings show a long hand-written migration history.

Entities implied by `CREATE TABLE` strings (column names abbreviated):

| Entity | Table(s) | Notable fields |
|---|---|---|
| Bank account | `bank_details`, `account` | masked/full account number, holder details, IFSC, `consentId`, `financialInformationProviderUuid`, `type`, `currentBalance`, `track`/`trackFrom`, `isHidden`, `nickname`, `firstPullCompleted`, `alertThresholdBalance`, `historicalAvailableSince` |
| FIP (bank) | `fip` | `fip_id`, name, logo, `is_valid_time`, `invalid_txn_id`, rating/review, twitter handle |
| Transaction | `transaction_v3` (current), `transaction`, `account_transaction` (older) | `amount`, `type`, `kind`, `mode`, `via`, `source`, `narration`, `summary`, `notes`, `reference`, `txn_timestamp`, `extracted_time`, `account_id`, `account_in`, embedded merchant (`merchant_id/name/logo/type/address`), embedded category (`category_id`, `category_subcategoryId`), `is_bookmarked`, `is_hidden`, `excluded_from_cash_flow`, `is_possible_duplicate`, split fields (`split_type`, `parent_transaction_id`, `splits`, `remaining_amount`), refund fields (`refund_group_id`, `remaining_refund_amount`), card-bill linkage (`linked_cc_account_id_for_bill`, `linked_bank_transaction_id`, `billing_cycle_id`), `recurring_expense_link_type`, `isF1Tagged`, `global_intelligent_tags`, BBPS ids, `allowed_actions_*` flags |
| Listing/paging | `transaction_listing_v3`, `transactions_key` | `viewTag` → transaction uuid (cached list views with remote keys) |
| Category | `categories`, `category_icons`, `category_icon_cross_ref` | `name`, `type`, `subtext`, `excludeFromSpendingSummary`, `isSingleIcon`; icons with `displayName`, `iconUrl` |
| Group | `transaction_group`, `transaction_in_group_v3` | name, pin rank, incoming/outgoing totals and counts |
| Receipt | `receipt_v3`, `receipt_download_status` | `file_key`, content type, upload state, `transaction_uuid` |
| Recurring expense | `recurring_expenses`, `expense_detail`, `expense_cycles`, `expense_calendar_cycle`, `recurring_due` | name, amount, `isVariable`, `frequency` plus custom day/week/month/year counts, `nextDueDate`, reminder settings, merchant link, per-cycle status and amount paid |
| Credit card | `card_types`, `parsers`, `credit_card_parsers`, `payment_networks`, `credit_card_status`, `oauth_tokens`, `cc_statement_passwords` | parser id/version/platform, linked email validity |
| Investments | `demat_accounts`, `brokers`, `isins`, `investments_holdings`, `demat_transactions`, `market_returns`, `mf_schemes`, `mf_transactions`, `xirr`, `fixed_deposits`, `nps_*`, `epf_summary_cache`, `investments_aggregation` | units, last traded price, ISIN, AMFI code, folio, XIRR vs benchmark, asset category/sub-category |
| Net worth | `net_worth_instruments`, `net_worth_graph_data`, `manual_instrument`, `manual_transaction_account`, `credit_bureau_loan_accounts` | instrument type enable flags, ownership percentage, opening balance |
| Sync state | `data_pull`, `next_data_pull`, `last_data_pull`, `refresh_stats`, `refresh_window`, `data_pull_selected_schedule`, `data_pull_paused`, `cache_readiness`, `data_cache`, `total_balance_account` | per-account last fetched timestamps, next scheduled time, `traceId`, chosen pull window, transaction availability range |
| Settings | `settings_*`, `lab_settings`, `user_notification_settings`, `user_tutorials`, `settings_tabs` | widget order/visibility, experimental flags, per-channel push/email toggles |

- **Implementation evidence (from binary):** Enumerations: `TransactionType {INCOMING, OUTGOING, BOTH}`, `TransactionSource {BANK, CREDIT_CARD, MANUAL}`, `MerchantType {FOLD, F1, GENERIC, CUSTOM, EXTERNAL}`, `AccountTrackingType {ACTIVELY, PASSIVELY, PASSIVELY_WITH_TRANSACTIONS}`, `TransactionSearchIn {MERCHANT, NARRATION, NOTES, TAG}`, `TransactionSortBy {AMOUNT, TXN_TIMESTAMP}`.
- **Implementation evidence (from binary):** API path shapes (single Ktor interface `money/fold/shared/network/remoteApi/MarbleRemoteAPI`): `/transactions`, `/transactions/search`, `/transactions/tag`, `/transactions/spending-summary`, `/transactions/cashflow`, `/transactions/export`, `/transactions/available_since`, `/spending-summary/detailed`, `/recurring-expenses/…`, `/refunds/groups`, `/receipts/upload-urls`, `/investments/mutual-funds/…`, `/investments/nps/…`, `/demat/accounts`, `/cb/…`, `/bbps/…`, `/settings/widgets`, `/settings/notifications`, `/oauth/google`, `/link/email`, `/chat/threads`, `/radar/…`. Strings such as `/dashboard/transactions/…` and `/dashboard/profile/…` are in-app navigation routes, not HTTP paths.
- **Implementation evidence (from binary):** Bundled assets are minimal: `assets/buttons.json` and `assets/scratch.json` (server-driven-UI sample payloads for a demo screen), two CSS files for Zendesk articles. No bundled merchant, category or bank lists; those arrive from the API and are cached in Room.

### 7. Categorisation and merchant clean-up

- **Implementation evidence (from binary):** No on-device rule tables, regex dictionaries or model files. Categories, icons and merchants are server entities cached locally (`categories`, `category_icons`, `Merchant(id=…)`, path `/recent_merchants`).
- **Implementation evidence (from binary):** "Intelligent tagging" is a server feature surfaced by flags: `lab_settings.useIntelligentTags`, `intelligentTagsFeedback`, per-transaction `isF1Tagged` and `global_intelligent_tags` (DTO `GlobalIntelligentTag(score=…)`), `MerchantType.F1`. User copy says it learns from the user's tagging and works best for a few named banks.
- **Implementation evidence (from binary):** Bulk propagation: `getSimilarTransactionsV3`, `EditTransactionViewModel.tagAllSimilarTransactions`, a "similar transactions" bottom sheet, and counters `autoTaggedCount` / `autoTaggedTransactionIds`.
- **Implementation evidence (from binary):** A feedback loop exists: screens `transaction_tagging_feedback/F1Feedback` and `PredictionFeedback`.
- **Implementation evidence (from binary):** Data-quality handling is explicit in the model: `fip.is_valid_time` / `invalid_txn_id` (per-bank flags for unreliable timestamps or ids), `is_possible_duplicate`, `detected_bank_transaction` ↔ card-bill linking, refund groups, splits, `excluded_from_cash_flow`.

### 8. Design tokens

- **Implementation evidence (from binary):** **Colour** (`res/values` via `aapt2 dump resources`). A two-layer system: named ramps, then semantic roles with light and night values.
  - Light ramps: `madison` navy (`#0A2D67` at 300, `#AFBEDE` at 000), `comet` blue-grey (`#F0F1F5` → `#20294C`), `forest` green (`#AAE4B1` → `#136317`), `roja` red (`#FCD4D4` → `#8B1313`), `calypso` teal (`#B7CDD7` → `#012637`), `grey000–700`.
  - Dark ramps are single letters: `n` neutrals (`#0D0D0D`, `#1F1F1F`, `#303030` … `#F5F5F5`), `a` accent blue (`#052A69` → `#82B0FF`), `s` success (`#003B07` → `#8DF099`), `d` danger (`#610606` → `#FA9292`).
  - Semantic roles: `canvasDefault`, `bgDefault/Inset/SuccessInset/DangerInset`, `fgDefault/Soft/Subtle/Muted/Faded`, `fgSuccess*`, `fgDangerDefault`, `borderDefault/Soft/Subtle/Muted`, `actionPrimary|Secondary|Tertiary` × `Bg/Fg/DisabledBg/DisabledFg`, `inputDefault*`/`inputDanger*`, `elementSegmentedPicker*`. Example: `actionPrimaryBg` = `#0A2D67` light, `#5C99FF` dark; `fgDefault` = `#20294C` light, `#F5F5F5` dark.
  - Three theme modes: `ThemeMode {Light, Dark, Black}`; many Lottie files ship `_light/_dark/_black` variants.
- **Implementation evidence (from binary):** **Fonts** (`res/font`): GT Walsheim (regular/medium/bold/black plus obliques) as the brand face, SF Pro Rounded (medium/bold), SF Compact, DejaVu Sans Mono (regular/bold, for figures), Noto Serif, a Devanagari face.
- **Implementation evidence (from binary):** **Type scale** is an enum `core/designSystem/theme/AuroraFont`: `HeadingLarge → HeadingXXSmall` (with `Thin` and `Alt` variants), `BodyXLarge/Large/Medium/Small` × `Regular/Semibold/Bold` (+ `Alt`), `LabelLarge/Medium/Small/XSmall` × weights, and a few `Misc*` one-offs. Point sizes are not recoverable from strings.
- **Implementation evidence (from binary):** **Spacing** (`dimen`): 8-pt scale with half steps — `space00_5`=4, `space01`=8, `space01_5`=12, `space02`=16, `space02_5`=20, `space03`=24, then +8 up to `space12`=96 dp.
- **Implementation evidence (from binary):** **Radius**: `radius_4, 6, 8, 10, 12, 16, 18, 20, 24, 26, 32, 34, 40, 52, 92`. **Icon sizes**: 16, 20, 24, 28, 32, 40, 48 dp.
- **Implementation evidence (from binary):** **Icons**: custom set exposed as enum `CrispyCons` (~330 entries) with name → drawable lookup; naming is PascalCase concept + optional size + optional style (`Calendar20`, `BellFilled`, `Cross24Thin`, `UserDuo`). Drawables use the `ic_` prefix (480 of them).
- **Implementation evidence (from binary):** **Components**: prefixes `Fold*` (`FoldBottomSheet`, `FoldActionSheet`, `FoldTabRow`, `FoldFloatingBottomBar`, `FoldLineChart`, `FoldConfetti`) and `Marble*` (`MarbleTheme`, `MarbleSnackbarBus`, `MarbleBannerBus`, `MarbleSnackBarType`). A server-driven "snippet" layer exists in `baseui/snippets`, `baseui/data` (`TextData`, click actions) and maps font and icon names from JSON to the enums above.

### Inferences

- Fold is a thin, cache-heavy client over a server that is the FIU: the app drives Finvu consent on-device, but fetching, normalising and categorising FI data happens server-side on a schedule, and the client syncs results into Room. Basis: the `DataPull*` enums and tables, the absence of any on-device parsing rules, the small worker set.
- Gmail access is delegated to the server: the client obtains a server auth code for `gmail.readonly` and posts it, and statements/alerts are read and parsed remotely. Basis: `serverAuthCode`, `GoogleOAuthRequest(authCode=…)`, `/oauth/google`, no Gmail API client classes seen in first-party packages.
- The `parser_fields` schema suggests statement/email parsing rules were once shipped to the client per card type and later moved server-side (the table is also dropped in a migration). PdfBox may now serve PDF viewing/password checks rather than extraction.
- "F1" is the internal name of the auto-tagging model or service.
- Refresh cadence is a user-chosen daily window (morning/noon/evening/night/sleep) plus a rate-limited manual refresh; the "next refresh" widget simply counts down to a server timestamp.
- The paid tier (RevenueCat "Fold Plus") gates CIBIL, MCP, extra Gmail accounts and ad removal.

### Unknowns

- Whether the CAMS consent path is live, and whether any AA other than Finvu is used server-side.
- Which bureau actually supplies scores in production (Equifax, CIBIL and CRIF strings all appear).
- Exact type sizes, line heights and elevation values (held as numeric constants in Compose code).
- How transactions are encrypted at rest, if at all (no SQLCipher classes seen; not conclusive).
- Whether `PollCCTnxForSummaryNotificationService` is dead code.
- The Setu relationship (BBPS biller aggregation is the likely use; only a domain suffix was seen).
- Server-side categorisation rules and merchant dictionary — not in the binary.

---

## BuyHatke (`com.buyhatke.assistant`) — Spend Lens

### 1. Framework

- **Implementation evidence (from binary):** React Native on Hermes, New Architecture. `assets/index.android.bundle` is Hermes bytecode v96 (21 MB, ~72k functions, ~86k strings); `libhermesvm.so`, `libreactnative.so`, `libjsi.so`, `libappmodules.so`, `libreact_codegen_*.so`, `libNitroModules.so` (`split_config.arm64_v8a.apk`).
- **Implementation evidence (from binary):** minSdk 24, targetSdk 36, compileSdk 36. `allowBackup=true`, `usesCleartextTraffic=true` (manifest).
- **Implementation evidence (from binary):** The application class is `com.pairip.application.Application` and `com.pairip.licensecheck.LicenseActivity` is declared: the build is wrapped by Play's integrity/licence protection. It was not bypassed; only unprotected tables were read.
- **Implementation evidence (from binary):** Notable native libs: `libreanimated.so`, `libworklets.so`, `librnscreens.so`, `libgesturehandler.so`, `libmaplibre.so`, `libpv_porcupine.so` (wake-word engine), `libsentry*.so`, `libcrashlytics*.so`, `libReactNativeVideo.so`, `libNitroImage.so`, `libQmBlur.so`, `libavif_android.so`, Fresco/Glide image codecs.
- **Implementation evidence (from binary):** Native Kotlin layer (`com/buyhatke/assistant`, ~830 classes) hosts overlays, the voice-interaction service, Glance widgets and custom RN modules: `SpendSyncBackgroundModule`, `OverlayPermissionManager`, `GrpcModule`, `FoodGzipModule`, `FoodAppLauncherModule`, `UserDefaultsManager`, `VoiceAssistantManager`, `BrowseDownloadGuardModule`, `RestartModule`.

### 2. Third-party libraries / SDKs

- **Networking:** axios and fetch in JS (bundle strings), OkHttp natively, a first-party gRPC bridge module, protobuf.
- **Storage:** AsyncStorage (`com/reactnativecommunity/asyncstorage`, SQLite table `catalystLocalStorage`), zustand with the persist middleware (bundle strings; ~50 `create…Slice` factories), Room for two small native DBs, DataStore Preferences, a cookie-manager module (`com/preeternal/reactnativecookiemanager`), keychain.
- **Analytics / attribution:** Firebase Analytics (collection, ad-id and ad-personalisation defaults all `true` in manifest meta-data), AppsFlyer (`com/appsflyer`), Microsoft Clarity session recording (`com/microsoft/clarity`, `assets/clarity.js`, `UploadSessionJob`), Facebook App Events (secret present, not recorded — Facebook client token in string resources).
- **Crash:** Sentry (JS, Android, NDK, session replay) and Firebase Crashlytics (collection default `false`).
- **Ads:** Google Mobile Ads, Meta Audience Network (`assets/audience_network.dex`), UMP consent, Privacy Sandbox ad services.
- **Auth:** Google Sign-In, Facebook Login, phone OTP with SMS User Consent (`ReactNativeSmsUserConsent` string), Truecaller (queries the `truecallersdk` scheme), Apple auth endpoint string, Biometric.
- **Payments:** no payment SDK classes; `<queries>` for UPI apps and `upi://`, `juspay://`, `credpay://` schemes plus Chromium Payment intents indicate UPI-intent / web checkout.
- **Maps / media:** MapLibre, react-native-video (Media3), Lottie, FastImage/Glide, SVG, CameraX + ML Kit barcode and face detection.
- **Voice:** Picovoice Porcupine with bundled keyword files (`res/raw/*.ppn`), Android `VoiceInteractionService`.
- **UI:** React Navigation, react-native-paper (Material 3 tokens), Reanimated/Worklets, Gesture Handler, FlashList, TrueSheet, i18next, bootsplash, Notifee, in-app browser, WebView.
- **Charts:** drawn with react-native-svg and Reanimated (`SpendHistoryGraphView`, pinch-zoom worklets); no charting package name seen.

### 3. Manifest

**Permissions (all declared):** `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `POST_NOTIFICATIONS`, `PACKAGE_USAGE_STATS`, `GET_TASKS`, `SYSTEM_ALERT_WINDOW`, `READ_CLIPBOARD`, `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `RECORD_AUDIO`, `CAMERA`, `FLASHLIGHT`, `USE_BIOMETRIC`, `USE_FINGERPRINT`, `VIBRATE`, `SCHEDULE_EXACT_ALARM`, `ACCESS_NOTIFICATION_POLICY`, `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, `com.google.android.gms.permission.AD_ID`, `ACCESS_ADSERVICES_AD_ID`, `ACCESS_ADSERVICES_ATTRIBUTION`, `ACCESS_ADSERVICES_TOPICS`, `ACCESS_ADSERVICES_CUSTOM_AUDIENCE`, `com.google.android.c2dm.permission.RECEIVE`, install-referrer bind, `com.android.vending.CHECK_LICENSE`, one Samsung and one Huawei store permission, and the app's own `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`.

- **Implementation evidence (from binary):** **Flagged absent:** `READ_SMS`, `RECEIVE_SMS`, `READ_CONTACTS`, `QUERY_ALL_PACKAGES`, any `NotificationListenerService`, any `AccessibilityService` (`aapt2 dump permissions`; manifest service list). The strings `READ_SMS`/`RECEIVE_SMS` in the JS bundle are React Native's generic permission-constant table.
- **Implementation evidence (from binary):** **Flagged present instead:** `PACKAGE_USAGE_STATS` + `SYSTEM_ALERT_WINDOW` (foreground-app detection and draw-over overlay), `READ_CLIPBOARD`, `RECORD_AUDIO`, fine location.
- **Implementation evidence (from binary):** No Gmail scope anywhere in dex or bundle strings. Google Sign-In is identity only.
- **Implementation evidence (from binary):** `<queries>` enumerates food, ride-hailing and UPI apps by scheme or package (for deep-linking and price comparison), in place of `QUERY_ALL_PACKAGES`.

**Activities.** `MainActivity` (exported, launcher via three seasonal `activity-alias` icons), `BhShareActivity` (exported; handles https links for two first-party hosts and `SEND`/`SEND_MULTIPLE` shares of text and images), `RideCompareActivity`, `UnlinkConfirmationActivity`, `VoiceDataActivity` (all exported, no filters), Notifee `NotificationReceiverActivity` (exported), Facebook `CustomTabActivity` (exported), plus ad/sign-in SDK activities.

**Deep links (`MainActivity`).** Scheme `buyhatke://` with hosts including `product_details`, `search`, `price_alerts`, `compare_price`, `cab_comparison`, `ride_details`, `spend_calculator`, `time_calculator`, `oauth_callback`, `view_vouchers`, `view_all_gift_cards`, `purchase_confirmation`, `grocery`, `grocery_search`, `food_compare`, `browse_webview`, `home_page`, `deals`; also `geo:` and an `autoVerify` http/https filter.
- **Implementation evidence (from binary):** Spend Lens is reachable at `buyhatke://spend_calculator` (manifest) and is called "spend calculator" internally (bundle: `SpendCalculatorScreen`, `SPEND_CALCULATOR_DEEP_LINK_PATH`).

**Services.** `BHFirebaseMessagingService`, RN Firebase messaging + headless service, `services.BackgroundOverlayService` (foreground, type `dataSync`), `services.MyVoiceInteractionService` (separate `:interactor` process) and `MyVoiceInteractionSessionService`, Notifee `ForegroundService` (type `dataSync`) and `ReceiverService`, WorkManager services, Clarity `UploadSessionJob`, Room invalidation service, Glance remote views.

**Receivers.** Three price-watch widget receivers (small/medium/large; custom action `…REFRESH_PRICE_WATCH`), Notifee `RebootBroadcastReceiver` (`BOOT_COMPLETED`, quick-boot), `NotificationAlarmReceiver`, `AlarmPermissionBroadcastReceiver` (exported), `BlockStateBroadcastReceiver`, RN Firebase messaging receiver, WorkManager receivers, Facebook token receivers.

**Providers.** `FacebookContentProvider` (**exported**), several non-exported `FileProvider`s, init providers for Firebase, Sentry, Notifee, ads, ML Kit, WorkManager (default initializer via `androidx.startup`).

### 4. How Spend Lens gets its data (and what it does not use)

- **Implementation evidence (from binary):** **Not AA, not SMS, not Gmail, not notifications, not accessibility.** Zero hits in the JS string table for Finvu, "account aggregator", CIBIL, Equifax or Sahamati; no Gmail scope; permissions as in §3. No CAS/MF Central/BBPS/MCP strings.
- **Implementation evidence (from binary):** **Mechanism: per-store account linking in an in-app WebView, then session-authenticated fetching of the user's order history.** Evidence chain, all from `assets/index.android.bundle` strings:
  1. A store list comes from the backend (`/spend-apis/sitesList/getAllSites`, `/spend-apis/details/getActiveSites`); stores are identified by a numeric `pos` id (an embedded map names large grocery, quick-commerce and marketplace stores).
  2. The user logs in to the store inside a WebView. Login success is detected from remote config keys `loginSuccessSelectorDom`, `loginSuccessSelectorApi`, `interceptAPIReg`, `interceptForLogin`, `spendUsernameSelectorObj` (DOM selectors and intercepted API responses).
  3. Session cookies are read with the native cookie manager and persisted/sent: `persistSpendLoginSessionCookie`, `handleSendCookieWithSpendUsernameDataFlow`, `postSpendLoginEnvelope`, log strings "`[Phase3] cookies for …`", `CookieManager.get failed for …`.
  4. A server-driven "phase" loop runs: the app asks `…/phaseApi/phaseDetails` for the next request specification, performs it against the store with the user's cookies (`requestApi`), applies a config-supplied `preParser` (regex) and `parser` (JSON path to an id array), and returns the result to `…/phaseApi/phaseResponse`. Progress is polled at `/spend-apis/appApiHandler/spend/progress` (state `progressOrderCount`, `progressPercentage`; logs "Starting Spend Calculation Phase…", "[PHASE COMPLETE] POS:").
  5. Per-store scraping recipes are remote JSON, not bundled: path shapes `/extension/configs-spendCalc/<env>/<pos>.json` and `/extension/configs-appWebView/<env>/appLiveSpendConfig.json`. The `extId` query parameter and "configs" naming match the browser extension's backend, and one string says spends can be captured "using our browser extension" and synced to the app.
  6. A second, passive path: a ~214k-character script is embedded for injection into store pages while the user shops in the in-app browser. It exposes a `window.__BH_BROWSE_SPEND__` hook, reads a templated `SPEND_CONFIG`, uses the page's own session (`credentials: "include"`, configured cookie and `localStorage` keys) to fetch order-list and order-detail pages, parses them with `DOMParser`/JSON paths, and posts typed messages (with `pos` and payload) to React Native through `ReactNativeWebView.postMessage`.
- **Implementation evidence (from binary):** Results are read back from the backend: `/spend-apis/details/getLastMonthSpend`, `/spend-apis/details/getTopMonthlySpend`, `/spend-apis/spend-graph/monthlySpend`, `/spend-apis/spendSavings/getMonthlySavingGraph`, `/spend-apis/spendSavings/getPriceJustification`, `/spend-apis/spendSavings/getTopScores`.
- **Implementation evidence (from binary):** Gating and identity: `/spend-apis/spend-calc/checkIfSpendAllowed`, a referral unlock ("Invite 2 friends to instantly unlock Spend Lens or wait 5 days"), and BuyHatke login by OTP, Google or Apple (`/spend-apis/login/send-otp`, `/google-auth`, `/apple-auth`).
- **Implementation evidence (from binary):** A sibling feature, "Time Calculator", reuses the same pipeline for watch-time on a video platform (`createTimeCalculatorSlice`, "youtube spend not allowed").
- **Implementation evidence (from binary):** The same cookie/WebView-bridge technique powers ride, food and grocery comparison (per-platform slices such as `createUberRideSlice`, `createFoodCompareSlice`, `createGrocerySlice`; `PLATFORM_PHASE_CONFIGS`; an injected network interceptor for a ride platform).

### 5. Background work

- **Implementation evidence (from binary):** **Spend sync runs as a foreground service with a wake lock.** JS: `runSpendSyncServiceTask`, `showSpendSyncService`, `updateSpendSyncService`, `stopSpendSyncService`, `handleSpendSyncServiceTimeout`, `acquireSpendSyncWakeLock`/`releaseSpendSyncWakeLock`, `spendSyncQueue`, `drainSpendSyncQueue`, `spendUnfinishedSyncs`, `checkForUnfinishedSpend`. Native: `nativeModules/spendSyncBackground/SpendSyncBackgroundModule` holding a `PowerManager.WakeLock`; Notifee `ForegroundService` with `foregroundServiceType=dataSync`. Notification ids/channels: `spend-sync`, `spend-sync-result-<…>`, `spend-sync-stopped`, `spend-sync-taking-long`; actions `spend_sync_skip`, `spend_sync_stop_all`.
- **Implementation evidence (from binary):** `BackgroundOverlayService` (foreground, `dataSync`) with `PACKAGE_USAGE_STATS` and `SYSTEM_ALERT_WINDOW`: a persistent service that detects supported shopping apps in the foreground and draws an overlay (`services/overlays/*`, `features/overlay/*`, strings "Checking usage stats permission…", "OverlayBanner").
- **Implementation evidence (from binary):** FCM via `BHFirebaseMessagingService` and RN Firebase headless service. Notifee handles local/scheduled notifications with exact alarms and reschedules on boot (`RebootBroadcastReceiver`, `NotificationAlarmReceiver`, Room table `work_data (id, notification, trigger, with_alarm_manager)`).
- **Implementation evidence (from binary):** WorkManager is present (default initializer); first-party workers could not be named because of obfuscation. Price-watch widgets refresh on `APPWIDGET_UPDATE` and a custom refresh broadcast. Clarity uploads via `JobScheduler`.
- **Implementation evidence (from binary):** No sync adapter. No visible schedule constants for spend sync (timeouts are numeric and not in the string table).

### 6. Local storage and data model

- **Implementation evidence (from binary):** **Spend data is not held in a local relational store.** The only first-party Room databases are `LoadTimeDatabase` (`load_time_logs`: `eventId, platform, pos, source, value, createdAt`) and `WishlistDatabase` (`wishlist_entity`: `entryId, url, alertId, pid`). No order/spend tables exist in dex or bundle SQL strings.
- **Implementation evidence (from binary):** JS state is zustand slices persisted to AsyncStorage (`catalystLocalStorage (key, value)`); Spend Lens state lives in `createSpendSlice`, `createSitesSlice`, `createAppWebviewLoginSlice`, `createTimeCalculatorSlice`. Store cookies are also cached in AsyncStorage ("Error loading cookies from AsyncStorage").
- **Implementation evidence (from binary):** State/field names implying the client-side model:
  - **Store / connection:** `pos`, `siteName`, `spendCalculatorSitesList`, `spendLoggedOutStores`, `spendLoginCheckedAt`, `spend_lens_login_timestamp`, `connectStatus`, account index (multiple accounts per store).
  - **Sync job:** `activeSpendJob`, `activeSpendJobPos`, `spendSyncQueue`, `syncUnfinishedPosList`, `spendStatus`, `progressOrderCount`, `progressPercentage`, `isSpendSyncSucceeded`.
  - **Aggregates:** `totalSpend`, `totalSpendAcrossStores`, `allStoresSpend`, `allStoresPreviousSpend`, `allSpendDelta`, `currentSiteSpend`, `orderCount`/`totalOrderCount`, `spendTs`.
  - **Lists:** `currentSiteTopSpendList` / `allStoresLastMonthSpendList` with item fields `topSpendName`, `topSpendAmount`, `topSpendDate`, `topSpendDescription`, `itemOrderCount`, `orderDate`, `orderId`, `spendId`, item URL.
  - **Breakdowns:** `topCategories`, `categoryBreakdownName`, `categoryBreakdownValue`; monthly series for the history graph with 6M / 1Y / Max filters.
  - **Savings:** `spendAnalysis` result with a price chart and "price justification" per purchase.
- **Implementation evidence (from binary):** Default currency is configurable (`DEFAULT_SPEND_CURRENCY`, `resolveSpendItemCurrency`), and the bundle carries Turkish strings, so the feature is not India-only.
- **Implementation evidence (from binary):** API path shapes: `/spend-apis/<area>/<action>` with areas `login`, `register`, `sitesList`, `details`, `spend-graph`, `spend-calc`, `spendSavings`, `referrals`, `extSavings`, `appApiHandler/{appConnect, spend, phaseApi, internal}`; most take an `extId` query parameter.
- **Implementation evidence (from binary):** Bundled assets: fonts, `clarity.js`, AppsFlyer and Audience Network payloads only. No bundled merchant, category or bank dictionaries and no SMS templates.

### 7. Categorisation and merchant clean-up

- **Implementation evidence (from binary):** None on device. The client receives ready-made category breakdowns and top-spend lists from `/spend-apis/details/*`; the app only formats them. No rule tables, category dictionaries or model files in the APK (the `.ppn` files are wake-word models).
- **Implementation evidence (from binary):** The "merchant" dimension is the store itself (`pos`), so merchant clean-up is unnecessary; item-level names come from the store's own order pages.
- **Implementation evidence (from binary):** The only on-device parsing logic is generic and config-driven: regex `preParser`, JSON-path `parser`, DOM selectors — all supplied by remote per-store JSON. A native `network/RegexDeserializer` class supports regex values in configs.

### 8. Design tokens

- **Implementation evidence (from binary):** **Fonts** (`assets/fonts`): Google Sans Flex in Regular, Medium, SemiBold, Bold, and a Condensed cut (Bold, ExtraBold, italics). Native widgets use `res/font` statics named by weight and optical size (`regular9pt`, `medium24pt`, `semibold24pt`, `bold24pt`).
- **Implementation evidence (from binary):** **Type scale** uses Material 3 role names in JS: `displayLarge/Medium/Small`, `headlineLarge/Medium/Small`, `titleLarge/Medium/Small`, `bodyLarge/Medium/Small`, `labelLarge/Medium/Small`; Spend Lens has its own constants objects `SPEND_TYPOGRAPHY`, `SPEND_DIMENSIONS`, `SPEND_STRINGS` and font keys `spendGoodiesBold/Medium`. Sizes are numeric and not recoverable.
- **Implementation evidence (from binary):** **Colour, JS theme:** Material 3 tonal palettes (`primary0…100`, `secondary*`, `neutral*`, `neutralVariant*`, `error0…99`) alongside app aliases (`background1/2/3`, `backgroundPrimary`, `borderLight/Mid/Subtle`, `grey50…700`, `brandColor`, `accentBackground`). About a thousand distinct hex literals are in the bundle, which points to heavy per-screen overrides rather than strict token use.
- **Implementation evidence (from binary):** **Colour, native resources:** an indigo brand ramp `slate_blue_50…900` (`#F0F4FF`, `#615FFF` at 500, `#4F46E5` at 700 used for `button_primary_bg`, `#312E81` at 900); cool-grey `neutral_50…900` (`#F9FAFB` … `#111827`); utility-style `blue_50…900`; accents `#10B981` (success/banner green), `#F05154` (crimson), `#EF6C00` (buy-now orange), `#F5A623` (tangerine). The ramps closely follow a popular utility-CSS palette.
- **Implementation evidence (from binary):** **Icons:** inline SVG React components prefixed `Svg` (~360, e.g. `SvgSpendAnalysis`, `SvgSpendTotalIcon`); Lottie for states (`src_lottie_autocoupon_*`).
- **Implementation evidence (from binary):** **Component naming:** `ModalView*` for dialogs (`ModalViewUnlockSpendLens`), `Bh*` for shared primitives (`BhBottomSheetModal`), feature-prefixed views (`TotalSpendHeroHeader`, `SpendGlassBar`, `SpendHistoryGraphView`, `TopSpendsListView`, `Last30DaysSpendView`, `SpendLoadingSkeleton`), sheet ids in kebab-case (`spend-lens-analysis-sheet`, `spend-lens-category-sheet`, `spend-lens-accounts-sheet`). Spend Lens is a three-tab screen: `spend_tab_total`, `spend_tab_store`, `spend_tab_goodies`.
- Spacing and radius constants are numeric in JS and were not recovered.

### Inferences

- Spend Lens is the mobile port of the BuyHatke browser extension's spend calculator: same backend namespace, same per-site config files, same `extId` identity. Coverage is therefore e-commerce, food, grocery and ride platforms where the user has an online account — not bank or card transactions.
- The heavy lifting (which requests to make, how to parse responses, categorisation, totals) is decided server-side and shipped as config or computed remotely; the app is an authenticated fetch-and-relay runtime. Raw order responses appear to transit BuyHatke's servers.
- It is unclear from strings alone whether store session cookies themselves are uploaded or only used locally; function names (`postSpendLoginEnvelope`, `handleSendCookieWith…`) suggest at least some session material is sent.
- Syncs are user-initiated and long-running (foreground notification, wake lock, queue, "unfinished session" recovery) rather than periodic background jobs.
- The approach depends on each store's private web endpoints and will break when they change; the remote-config design exists to patch that without an app release.

### Unknowns

- Whether cookies/tokens for third-party stores leave the device, and how they are protected at rest (AsyncStorage is unencrypted by default).
- The contents of the per-store configs (fetched at run time; not in the APK, and not fetched for this audit).
- Server-side categorisation taxonomy and how item names map to categories.
- Spend-sync timeouts, retry counts and queue limits.
- Names and schedules of first-party WorkManager workers (obfuscated).
- What the pairip wrapper hides, if anything, beyond licence checks.
- Exact type sizes, spacing and radius scales.

---

## Wealthfolio (open source)

See `03-spend-lens-and-wealthfolio.md` and `05-correctness-and-implementation.md` for source-code citations.
