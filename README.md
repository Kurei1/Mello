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
[![Ko-fi](https://img.shields.io/badge/Support-Ko--fi-FF5E5B?style=for-the-badge&logo=ko-fi&logoColor=white)](https://ko-fi.com/kurei1)

[Project Page & Reviews](https://kurei.kureiuser.workers.dev/project.html?id=mello) · [Download Latest Release](https://github.com/Kurei1/Mello/releases/latest) · [Report a Bug](https://github.com/Kurei1/Mello/issues)

</div>

---

## Overview

**Mello** is a free, ad-free, open-source Android assistant built for Algerian university students to automate daily meal bookings in the **PROGRES** (`app.progres.webetu`) student portal and keep tickets organized. Your login credentials stay encrypted locally on your device and never leave it.

---

## Features

### Smart Weekly Agenda & Alternating Restaurants
- **7-Day Meal Planner** — configure Breakfast, Lunch, and Dinner per day with individual restaurant selections.
- **Weekly Alternating Restaurants** — automatically swap between two restaurants every Sunday with live **this week / next week** indicators.
- **Offline Setup** — configure your agenda, schedules, and preferences anytime with an unobtrusive offline indicator when no internet is available.

### Automated PROGRES Booking & Calibration
- **One-Tap & Scheduled Auto-Booking** — uses Android's Accessibility Service to open PROGRES, sign in locally, navigate to University Services, select your date/meal/restaurant, and confirm your reservation.
- **Dynamic UI Tracking & Smart Recovery** — automatically adapts to scrolled screens, detects restaurant changes, and retries in-page before escalating.
- **Guided Floating Calibration** — interactive floating ring & tooltip calibration flow with live screen sync and auto-snap markers.

### Per-Day Scheduler, Presets & Reminders
- **Smart Day Presets** — enable any day on the **Default** preset or customize it; edits automatically save to that day's own reusable preset without mutating Default, and can be selected from any other day.
- **Reminders & Full-Screen Alarms** — exact-alarm booking reminders, customizable alert sounds, and automatic network retry if you're offline when a booking window opens.

### Live Tickets & PROGRES Language Display
- **Mrev Ticket Mirror & History** — track confirmed, pending, and past reservations with customizable ticket colors.
- **Extracted Data from PROGRES (3×3 Language Picker)** — independently choose how **Restaurants**, **Meals**, and **Days** are displayed in **English**, **العربية**, or **Français** (with built-in Algerian university/city translation).

### Privacy, Built-in Updater & Feedback
- **Local-Only Encrypted Credentials** — student ID and password are stored in Android Keystore `EncryptedSharedPreferences`, protected behind biometric/device PIN lock, and never sent to any third-party server.
- **In-App Update Checker** powered by GitHub Releases (`Settings → About → Check for Updates`).
- **In-App Feedback & Reviews** with direct developer chat and 5-star (half-star) reviews.
- **Multi-language UI** supporting **English**, **Français**, and **العربية (RTL)** with Light, Dark, and System themes.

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

> **Note:** `.env`, `local.properties`, and `app/google-services.json` are excluded from version control. To enable Supabase/Firestore feedback syncing in your own build, provide your own `.env` (`SUPABASE_URL`, `SUPABASE_PUBLISHABLE_KEY`) and `app/google-services.json`.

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
