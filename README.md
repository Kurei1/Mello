<div align="center">

<p dir="rtl">
  <strong>بسم الله الرحمان الرحيم</strong><br />
  اللهم علمنا ما ينفعنا، وانفعنا بما علمتنا، وزدنا علما
</p>

# Mello

**Automated PROGRES University Meal Booking Assistant & Ticket Organizer for Android**

[![Platform](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/Kurei1/Mello/releases)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue?style=for-the-badge)](LICENSE)
<br />
[![GitHub Downloads](https://img.shields.io/github/downloads/Kurei1/Mello/total?style=for-the-badge&logo=github&color=10B981&label=Downloads)](https://github.com/Kurei1/Mello/releases)
[![GitHub Stars](https://img.shields.io/github/stars/Kurei1/Mello?style=for-the-badge&logo=github&color=F59E0B&label=Stars)](https://github.com/Kurei1/Mello/stargazers)
[![Obtainium](https://img.shields.io/badge/Obtainium-Install%20%26%20Auto--Update-8B5CF6?style=for-the-badge&logo=android&logoColor=white)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22kurei.mello.app%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2FKurei1%2FMello%22%2C%22author%22%3A%22Kurei%22%2C%22name%22%3A%22Mello%22%2C%22preferredApkIndex%22%3A0%2C%22additionalSettings%22%3A%22%7B%5C%22includePrereleases%5C%22%3Atrue%2C%5C%22fallbackToOlderReleases%5C%22%3Atrue%2C%5C%22filterReleaseTitlesByRegEx%5C%22%3A%5C%22%5C%22%2C%5C%22filterReleaseNotesByRegEx%5C%22%3A%5C%22%5C%22%2C%5C%22verifyLatestTag%5C%22%3Afalse%2C%5C%22sortMethodChoice%5C%22%3A%5C%22date%5C%22%7D%22%7D)
[![Ko-fi](https://img.shields.io/badge/Support-Ko--fi-FF5E5B?style=for-the-badge&logo=ko-fi&logoColor=white)](https://ko-fi.com/kurei1)

[Project Page & Reviews](https://kurei.kureiuser.workers.dev/project.html?id=mello) · [Download Latest Release](https://github.com/Kurei1/Mello/releases/latest) · [Install via Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22kurei.mello.app%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2FKurei1%2FMello%22%2C%22author%22%3A%22Kurei%22%2C%22name%22%3A%22Mello%22%2C%22preferredApkIndex%22%3A0%2C%22additionalSettings%22%3A%22%7B%5C%22includePrereleases%5C%22%3Atrue%2C%5C%22fallbackToOlderReleases%5C%22%3Atrue%2C%5C%22filterReleaseTitlesByRegEx%5C%22%3A%5C%22%5C%22%2C%5C%22filterReleaseNotesByRegEx%5C%22%3A%5C%22%5C%22%2C%5C%22verifyLatestTag%5C%22%3Afalse%2C%5C%22sortMethodChoice%5C%22%3A%5C%22date%5C%22%7D%22%7D) · [Report a Bug](https://github.com/Kurei1/Mello/issues)

</div>

---

## Overview

**Mello** is a free, ad-free, open-source Android assistant built for Algerian university students to automate daily meal bookings in the official **PROGRES** (`app.progres.webetu`) app and organize their local meal tickets.

Mello is **not** affiliated with MESRS, ONOU, or the official PROGRES team, and it never calls PROGRES servers directly or modifies the PROGRES app. Your PROGRES student ID and password stay encrypted on your device and never leave it. Network requests are strictly limited to optional in-app developer feedback (Supabase with Firebase Firestore fallback), update/announcement checks (GitHub), and a one-time install counter (stores only a one-way IP hash + country code; raw IP is not stored).

---

## Installation

### Option 1: Direct APK
Download the latest APK directly from [GitHub Releases](https://github.com/Kurei1/Mello/releases/latest) and open it to install. If Google Play Protect shows a warning for a newly signed release, tap **More details → Install anyway**.

### Option 2: Obtainium (Recommended Fallback & Auto-Updates)
**[Add Mello to Obtainium (1-Click Import)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22kurei.mello.app%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2FKurei1%2FMello%22%2C%22author%22%3A%22Kurei%22%2C%22name%22%3A%22Mello%22%2C%22preferredApkIndex%22%3A0%2C%22additionalSettings%22%3A%22%7B%5C%22includePrereleases%5C%22%3Atrue%2C%5C%22fallbackToOlderReleases%5C%22%3Atrue%2C%5C%22filterReleaseTitlesByRegEx%5C%22%3A%5C%22%5C%22%2C%5C%22filterReleaseNotesByRegEx%5C%22%3A%5C%22%5C%22%2C%5C%22verifyLatestTag%5C%22%3Afalse%2C%5C%22sortMethodChoice%5C%22%3A%5C%22date%5C%22%7D%22%7D)** — automatically pre-configures Mello's GitHub repository (including beta/pre-releases) in Obtainium for clean installs and automatic updates. If Obtainium isn't installed yet, the page guides you to install [Obtainium](https://github.com/ImranR98/Obtainium/releases) first.

---

## Features

### Smart Weekly Agenda & Alternating Restaurants
- **7-Day Meal Planner** — configure Breakfast, Lunch, and Dinner per day with individual restaurant selections.
- **Weekly Alternating Restaurants** — automatically swap between two restaurants every Sunday with live **this week / next week** indicators.
- **Offline Setup** — configure your agenda, schedules, and preferences anytime with an unobtrusive offline indicator when no internet is available.

### Automated PROGRES Booking & Calibration
- **One-Tap & Scheduled Auto-Booking** — uses Android's Accessibility Service to open PROGRES, sign in locally, navigate to University Services, select your date/meal/restaurant, and confirm your reservation.
- **2FA-Compatible Pause & Resume** — automatically detects PROGRES's two-factor verification screen (AR/FR/EN), pauses with a live 2-minute countdown HUD so you can copy your code from an authenticator/SMS/email app, resumes automatically once verified, and offers a 10-second **"I'm still trying to get the code (+2m)"** extend button if you need more time.
- **Dynamic UI Tracking & Smart Recovery** — automatically adapts to scrolled screens, detects restaurant changes, and retries in-page before escalating.
- **Guided Floating Calibration** — interactive floating ring & tooltip calibration flow with live screen sync and auto-snap markers.

### Per-Day Scheduler, Presets & Reminders
- **Smart Day Presets** — enable any day on the **Default** preset or customize it; edits automatically save to that day's own reusable preset without mutating Default, and can be selected from any other day.
- **Reminders & Full-Screen Alarms** — exact-alarm booking reminders, customizable alert sounds, and automatic network retry if you're offline when a booking window opens.

### Live Tickets & PROGRES Language Display
- **Mrev Ticket Mirror & History** — track confirmed, pending, and past reservations with customizable ticket colors.
- **Extracted Data from PROGRES (3×3 Language Picker)** — independently choose how **Restaurants**, **Meals**, and **Days** are displayed in **English**, **العربية**, or **Français** (with built-in Algerian university/city translation).

### Privacy, Built-in Updater & Feedback
- **Local-Only Encrypted Credentials** — student ID and password are stored in Android Keystore `EncryptedSharedPreferences`, gated by biometric/device PIN lock, never displayed in the UI once saved (write-only field; changing Student ID requires entering a new password), and never sent to any external server.
- **Signature-Verified In-App Updater** powered by GitHub Releases (`Settings → About → Check for Updates`); downloaded APKs are checked against the installed package name and signing certificate before installation.
- **Optional In-App Feedback & Reviews** — supports bug reports (with optional sanitized logs stored in a private bucket), feature requests, and developer replies via Supabase, with automatic Firebase Firestore fallback.
- **Multi-language UI** supporting **English**, **Français**, and **العربية (RTL)** with Light, Dark, and System themes.

---

## Permissions & Privacy: What Leaves Your Phone

Mello only runs automation when you explicitly grant Android's Accessibility permission and trigger a session (either via a scheduled alarm/reminder or **Book Now**).

### Declared Android Permissions

| Permission | Required? | Purpose | Primary Component |
| :--- | :--- | :--- | :--- |
| `BIND_ACCESSIBILITY_SERVICE` | **Yes** (core booking) | Reads PROGRES UI text and taps calibrated/matched controls inside `app.progres.webetu`, and dismisses `com.android.systemui` fingerprint prompt overlays when needed. Scoped via `android:packageNames="app.progres.webetu,com.android.systemui"`. | [`ProgresAccessibilityService.kt`](app/src/main/java/com/mealbooker/app/service/ProgresAccessibilityService.kt), [`accessibility_service_config.xml`](app/src/main/res/xml/accessibility_service_config.xml) |
| `SYSTEM_ALERT_WINDOW` | Optional (calibration & HUD) | Displays the floating calibration target rings and the live **"Continue Later"** status border/stop button during active runs. | [`CalibrationOverlayService.kt`](app/src/main/java/com/mealbooker/app/service/CalibrationOverlayService.kt), [`WorkerHudOverlay.kt`](app/src/main/java/com/mealbooker/app/service/WorkerHudOverlay.kt) |
| `USE_BIOMETRIC` | Optional | Protects **Login Info** behind your phone's fingerprint or device PIN/pattern before allowing access. | [`AccountScreen.kt`](app/src/main/java/com/mealbooker/app/ui/screens/AccountScreen.kt) |
| `POST_NOTIFICATIONS` | Optional | Shows booking status notifications, reminders, restaurant mismatch alerts, and reply badges. | [`NotificationHelper.kt`](app/src/main/java/com/mealbooker/app/service/NotificationHelper.kt) |
| `SCHEDULE_EXACT_ALARM` | Optional | Fires scheduled daily auto-booking runs, reminders, and pre-midnight retries on time. | [`BookingScheduler.kt`](app/src/main/java/com/mealbooker/app/service/BookingScheduler.kt) |
| `RECEIVE_BOOT_COMPLETED` | Optional | Re-registers scheduled alarms cleanly after the phone restarts. | [`BookingAlarmReceiver.kt`](app/src/main/java/com/mealbooker/app/service/BookingAlarmReceiver.kt) |
| `ACCESS_NOTIFICATION_POLICY` | Optional | Lets Mello temporarily bypass Do Not Disturb for urgent missed-meal alarms only if you enable that toggle. | [`ProgresAccessibilityService.kt`](app/src/main/java/com/mealbooker/app/service/ProgresAccessibilityService.kt), [`AccountScreen.kt`](app/src/main/java/com/mealbooker/app/ui/screens/AccountScreen.kt) |
| `USE_FULL_SCREEN_INTENT` | Optional | Displays the full-screen missed-meal alarm (`AlarmActivity`) when enabled. | [`AlarmActivity.kt`](app/src/main/java/com/mealbooker/app/AlarmActivity.kt) |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Optional | Helps prevent the OS from killing scheduled alarms or WorkManager checks. | [`AccountScreen.kt`](app/src/main/java/com/mealbooker/app/ui/screens/AccountScreen.kt) |
| `REQUEST_INSTALL_PACKAGES` | Optional | Lets Android open the system installer after the in-app updater downloads and signature-verifies a release APK. | [`MelloUpdateManager.kt`](app/src/main/java/com/mealbooker/app/data/update/MelloUpdateManager.kt) |
| `INTERNET` & `ACCESS_NETWORK_STATE` | Optional | Used for update/announcement checks, one-time IP-hashed install registration, optional Feedback chat, and checking whether the device is online before booking. Core local scheduling works offline. | [`NetworkRetryWorker.kt`](app/src/main/java/com/mealbooker/app/service/NetworkRetryWorker.kt), [`ServerChecker.kt`](app/src/main/java/com/mealbooker/app/data/feedback/ServerChecker.kt) |
| `VIBRATE` | Supporting | Vibration feedback for notifications and missed-meal alarms. | [`AlarmActivity.kt`](app/src/main/java/com/mealbooker/app/AlarmActivity.kt), [`NotificationHelper.kt`](app/src/main/java/com/mealbooker/app/service/NotificationHelper.kt) |

> **Package visibility (`<queries>`):** Mello declares `<package android:name="app.progres.webetu" />` so Android lets it check/launch the official PROGRES app. It does not query all installed apps. *(Note: AndroidX WorkManager also merges standard `WAKE_LOCK` / foreground-execution permissions automatically at build time for background retry & announcement sync workers.)*

### What NEVER Leaves Your Phone
- **Your PROGRES student ID and password** (stored only in hardware-backed/Keystore `EncryptedSharedPreferences`; `android:allowBackup="false"`; never transmitted to Supabase, Firestore, Cloudflare, GitHub, or logs).
- **Your weekly meal agenda, scheduler times, presets, and calibration coordinates** (stored locally in Room DB and private app `SharedPreferences`).
- **Your `UN...` ticket codes, QR/reservation identifiers, and screenshots** (on-screen UI strings are matched locally; `MelloLogger` redacts `UN...` codes, credentials, and tokens before saving locally and again before exporting optional bug logs; pixel checks in `readDayCardGreenStates()` stay strictly in RAM and never leave memory).
- **Zero requests to MESRS / ONOU / PROGRES servers** — Mello does not communicate with PROGRES backend APIs.

### What Leaves Your Phone (Every External Network Connection)

| Destination | When It Runs | Exact Data Sent | Source File |
| :--- | :--- | :--- | :--- |
| **GitHub** (`api.github.com`, `github.com`, `raw.githubusercontent.com`) | Update checks & public banner/notification sync (launch & WorkManager every 30m / 5h). | Standard HTTPS GET (`User-Agent: Mello-Android`) for public release metadata and JSON notices. No personal identifiers or local data sent. | [`MelloUpdateManager.kt`](app/src/main/java/com/mealbooker/app/data/update/MelloUpdateManager.kt), [`RemoteNotifSyncWorker.kt`](app/src/main/java/com/mealbooker/app/service/RemoteNotifSyncWorker.kt) |
| **Cloudflare Worker** (`kurei.kureiuser.workers.dev/api/member-register`) | **Once per install**, only after accepting Terms (`KEY_MEMBER_REGISTERED`). | `{ "app_id": "mello" }`. The edge worker hashes `CF-Connecting-IP` and reads Cloudflare's 2-letter country header into Supabase `app_members` solely to count unique installs (raw IP is not stored). | [`ServerChecker.kt`](app/src/main/java/com/mealbooker/app/data/feedback/ServerChecker.kt) |
| **Supabase** (Auth, Postgres REST, Private Storage bucket `Mello-tickts`) | **Only** when you open Feedback to submit a ticket/reply, view attachments, or silently check replies on an **already-open ticket**. | Anonymous session UID, ticket category, subject/message text, `DeviceInfoHelper` summary (`Brand Model • Android API • Mello vX.Y.Z`), optional user-picked attachment, and — **only if you explicitly turn ON the opt-in "Include diagnostic logs" toggle (off by default)** — a sanitized `mello-logs-*.txt` bundle (contains booking dates, meal types, and restaurant names for debugging; excludes student ID, password, `UN...` ticket codes, and tokens). Never sent on Reviews. | [`ServerChecker.kt`](app/src/main/java/com/mealbooker/app/data/feedback/ServerChecker.kt), [`FeedbackModels.kt`](app/src/main/java/com/mealbooker/app/data/feedback/FeedbackModels.kt), [`MelloLogger.kt`](app/src/main/java/com/mealbooker/app/data/log/MelloLogger.kt) |
| **Firebase Firestore** (`apps/mello/{category}/{ticketId}`) | **Fallback only** — when Supabase is unreachable, unconfigured, or hits limits; plus a max once-per-24h check if you have an open Firestore ticket. | Same anonymous Feedback ticket/message fields as above (anonymous `FirebaseAuth` UID, ticket text, device summary). Never receives credentials, PROGRES data, or analytics outside Feedback. | [`ServerChecker.kt`](app/src/main/java/com/mealbooker/app/data/feedback/ServerChecker.kt) |

### Why Both Supabase and Firebase Firestore Are Present
We state **"local-only"** specifically for your **PROGRES credentials, meal schedules, and reservation data** — none of those ever touch any cloud backend.

Both **Supabase** and **Firebase Firestore** are included exclusively for the optional **in-app Feedback & Bug Report system** (`FeedbackScreen.kt` / `ServerChecker.kt`):
1. **Supabase is the primary feedback backend** (Postgres REST for tickets/replies + private Storage bucket `Mello-tickts` for screenshots and opt-in bug logs).
2. **Firebase Firestore is strictly an automatic overflow fallback** (`apps/mello/{category}/{ticketId}`): if a community build omits `.env`, or if the free-tier Supabase project pauses/hits a limit or returns an error, feedback submission seamlessly falls back to Firestore so student bug reports aren't dropped.
3. **Neither backend is used for telemetry, ads, analytics, PROGRES login syncing, or automated booking.** If you never open Feedback and never submit a ticket, neither Supabase nor Firestore stores any user tickets for your device.

---

## Tech Stack

| Layer | Technology |
| :--- | :--- |
| Language & UI | Kotlin, Jetpack Compose, Material 3 |
| Automation | Android Accessibility Service, WindowManager Overlay |
| Scheduling | AlarmManager (Exact Alarms), WorkManager |
| Local Storage | Room Database, AndroidX Security Crypto (`EncryptedSharedPreferences`) |
| Auth & Lock | AndroidX BiometricPrompt |
| Feedback & Updates | Supabase REST API, Firebase Firestore (fallback), GitHub Releases API |

---

## Building from Source

### Prerequisites
- **Android Studio** (Ladybug or newer) or **JDK 17**
- **Android SDK 34** (minimum supported device: API 26 / Android 8.0)

### Steps
```bash
git clone https://github.com/Kurei1/Mello.git
cd Mello
./gradlew assembleRelease
```

> **Note:** `.env`, `local.properties`, and `app/google-services.json` are excluded from version control. A fresh clone compiles (`./gradlew assembleRelease`) and runs unit tests (`./gradlew testDebugUnitTest`) out of the box without them — the `google-services` Gradle plugin is only applied when `app/google-services.json` exists, and debug signing is used when `keystore.properties` is absent. To enable Supabase/Firestore feedback syncing in your own build, provide your own `.env` (`SUPABASE_URL`, `SUPABASE_PUBLISHABLE_KEY`) and `app/google-services.json`.

---

## Support

Mello is built and maintained independently. If you enjoy using it:
- Visit the [Project Page & Reviews](https://kurei.kureiuser.workers.dev/project.html?id=mello)
- Support development on [Ko-fi](https://ko-fi.com/kurei1)
- Star this repository or share feedback inside the app

---

## License & Credits

Mello is free software licensed under the **GNU General Public License v3.0 (GPL-3.0)** — see [LICENSE](LICENSE) for details.

- **AndroidX, Jetpack Compose, Material 3, Room, WorkManager, Security Crypto, Biometric, Kotlin Coroutines** — Apache License 2.0

---

## Even More Details (Technical & Institutional Review)

This section documents Mello's internal boundaries and safeguards in full detail for security reviewers and institutional evaluators (such as **MESRS** and **ONOU**).

### 1. Independence & Non-Affiliation
- Mello is an independent, unofficial open-source student tool. It has no affiliation with **MESRS**, **ONOU**, or the official **PROGRES** engineering team.
- On first launch (and whenever terms change — currently `terms_accepted_v2` in [`TermsDisclaimerScreen.kt`](app/src/main/java/com/mealbooker/app/ui/screens/TermsDisclaimerScreen.kt)), users must explicitly read and accept the disclaimer before any setup or network registration runs.

### 2. Zero Server Tampering, Zero Code Injection, Zero Reverse-Engineering Bypass
- Mello **never** makes HTTP requests to MESRS, ONOU, or PROGRES backend APIs, never hooks or injects code into `app.progres.webetu`, and never ships or extracts official private keys or server secrets.
- Every automated booking runs visibly in the foreground on the student's own phone against the unmodified official PROGRES app using standard Android Accessibility gestures (`AccessibilityService.dispatchGesture`), clicking the same on-screen UI elements the student themselves configured.
- **Two-Factor Authentication (2FA) boundary:** During login, if PROGRES presents an optional 2FA setup reminder with a **"Later"** button, Mello may dismiss that prompt to reach the meal portal. If **2FA verification is enabled** on the student's PROGRES account (`Two-factor verification` / `Vérification en deux étapes` / `التحقق بخطوتين`), Mello **never attempts to bypass it** — it detects the verification code screen, pauses automation with a 2-minute HUD countdown (allowing the student to switch to an authenticator/email/SMS app to copy their code), auto-resumes as soon as verification completes, or offers a 10-second **"I'm still trying to get the code (+2m)"** extend button before stopping cleanly if timed out.
- **Explicit Session Control:** Background automation is gated by single-use session tokens in [`AutomationDispatcher.kt`](app/src/main/java/com/mealbooker/app/service/AutomationDispatcher.kt) (unless the student separately toggles manual auto-login on the login form). Opening PROGRES manually never triggers background bookings, and an always-visible **"Continue Later"** overlay button ([`WorkerHudOverlay.kt`](app/src/main/java/com/mealbooker/app/service/WorkerHudOverlay.kt)) stops automation immediately on tap.

### 3. Why the Accessibility Service Is Configured the Way It Is
All accessibility configuration lives in [`accessibility_service_config.xml`](app/src/main/res/xml/accessibility_service_config.xml) and [`ProgresAccessibilityService.kt`](app/src/main/java/com/mealbooker/app/service/ProgresAccessibilityService.kt):
- **Package Allowlist (`android:packageNames="app.progres.webetu,com.android.systemui"`):**
  - `app.progres.webetu`: Required to read PROGRES meal/restaurant screens and tap calibrated elements.
  - `com.android.systemui`: Required **only** to detect when Android's system fingerprint sheet (`BiometricPrompt`) blocks PROGRES's App Lock screen during a scheduled run so Mello can send `GLOBAL_ACTION_BACK` and switch to password login. Note that `android:packageNames` filters OS-dispatched `AccessibilityEvent` callbacks to those two packages only; because `flagRetrieveInteractiveWindows` and `canPerformGestures` are enabled, the service still enforces strict package isolation in code (`onAccessibilityEvent`, `findTargetAppRoot()`, `ProgresScreenIntelligence.analyze()`, and `startRecordingBiometricWatch()` restricted to `com.android.systemui` / biometric windows) so other apps are ignored and never gestured on.
- **Runtime Window Isolation (`findTargetAppRoot` & `ProgresScreenIntelligence`):**
  - `findTargetAppRoot()` returns `null` unless a window belonging to `app.progres.webetu` is active or present in `windows` — it never falls back to another app's root node.
  - `fillUsername()`, `fillPassword()`, and `performLoginClick()` immediately return if `findTargetAppRoot()` is `null`, guaranteeing credentials are never typed into any non-PROGRES window.
  - [`ProgresScreenIntelligence.analyze()`](app/src/main/java/com/mealbooker/app/service/ProgresScreenIntelligence.kt) filters every `AccessibilityWindowInfo` by `packageName == "app.progres.webetu"` before extracting UI lines or matching buttons.
- **Why `flagRetrieveInteractiveWindows` and `canTakeScreenshot="true"` Are Declared:**
  - `flagRetrieveInteractiveWindows`: Necessary because modal dialogs inside PROGRES (confirmation popups, dropdown overlays) and Android's `BiometricPrompt` render in separate layered windows.
  - `canTakeScreenshot="true"`: Used **exclusively** inside `readDayCardGreenStates()` on `ProgresScreen.BOOKING_PAGE` (Android 11+ / API 30+, gated on `isProgresInForeground() && findTargetAppRoot() != null`). PROGRES does not expose selected-day color state in Android's accessibility node tree, so Mello samples 4 pixels around each of the 3 day cards to tell whether a card already has a green background (works in both Dark and Light PROGRES themes). Both the `HardwareBuffer` and temporary in-memory `Bitmap` are closed/recycled immediately in `finally` — **no screenshot is ever saved to disk or transmitted over any network**.

### 4. On-Device Credential Security Model
- Implemented in [`SecurePreferences.kt`](app/src/main/java/com/mealbooker/app/data/pref/SecurePreferences.kt):
  - Student ID and password are stored separately from general app settings inside `meal_booker_secure_prefs`, encrypted with AndroidX Security Crypto (`AES256_SIV` keys + `AES256_GCM` values backed by Android Keystore `MasterKey`).
  - Anonymous Supabase Feedback session tokens (`supa_access_token`, `supa_refresh_token`, `supa_user_id`) are also stored inside the same Keystore-backed `EncryptedSharedPreferences` file via `SecurePreferences` (with automatic migration and removal of any legacy plaintext keys, and no plaintext disk fallback).
  - There is **no plaintext fallback**: if Android Keystore is corrupted or unavailable, Mello resets/retries Keystore cleanly and refuses to save plaintext credentials (`android:allowBackup="false"` in `AndroidManifest.xml` also excludes app data from ADB/cloud backups).
  - Opening **Login Info** requires `BiometricPrompt` authentication (fingerprint or device PIN/pattern). Even after unlocking, the saved password is **never** loaded back into UI state (`AccountScreen.kt`): the password box stays empty (`New Password (optional)`), and editing the Student ID to a new account explicitly blocks saving until a new password is entered.

### 5. Diagnostic Log Sanitization & Private Storage
- Implemented in [`MelloLogger.kt`](app/src/main/java/com/mealbooker/app/data/log/MelloLogger.kt):
  - Local logs are capped at 512 KB/day and auto-pruned after 7 days inside app-private `filesDir/logs/`.
  - Before writing any line to disk — and again when building an export bundle — `secretPatterns` automatically scrubs `password`/`token`/`apikey`/`bearer`/`secret` assignments, JWTs/API keys, `TICKET:...` lines, and `UN...` reservation codes with `[REDACTED]`.
  - Logs are **never** uploaded automatically and the **"Include diagnostic logs"** checkbox is **off by default** (strictly opt-in). Before enabling it, the UI explicitly informs the user that the sanitized log includes booking dates, meal types, and restaurant names for troubleshooting (never student ID, password, `UN...` ticket codes, or tokens). When opted in on a non-review ticket, the bundle is uploaded via authenticated Supabase Storage into a **private (`public = false`)** bucket (`Mello-tickts`) scoped to `mello/<anonymous_uid>/<ticket_id>/...`, readable only via authenticated short-lived signed URLs (`expiresIn: 300`).

### 6. Update Verification & Building from Source
- [`MelloUpdateManager.kt`](app/src/main/java/com/mealbooker/app/data/update/MelloUpdateManager.kt) calls `isGenuineUpdate(context, apk)` both right after downloading an APK (and when checking cached APKs) and at the start of `installApk()`. Any APK whose `packageName` (`kurei.mello.app`) or signing certificates do not exactly match the currently running signed app is immediately deleted and blocked before Android's package installer is opened.
- This repository includes the official **Gradle 8.10.2** wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.jar`, `gradle/wrapper/gradle-wrapper.properties`) so any reviewer can verify and compile the entire Kotlin/Compose source tree directly via `./gradlew assembleRelease` and run the JVM unit test suite (`app/src/test/`) via `./gradlew testDebugUnitTest` (covering diagnostic log redaction, AR/FR/EN PROGRES screen & 2FA classification, restaurant/date matching, and version comparison).
- [`docs/AI_READINESS.md`](docs/AI_READINESS.md) is an architecture planning note only — **zero AI models, voice libraries, or LLM dependencies** are bundled or downloaded in the current app.
