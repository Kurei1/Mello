# MealBooker (مساعد حجز الوجبات - PROGRES)

An Android companion application that acts as an automated agenda to book university meals in Algeria's **PROGRES** (`app.progres.webetu`) student portal.

---

## 🌟 Why MealBooker?

In the official PROGRES app:
- Students can only book meals **up to 3 days in advance**.
- Booking windows are strict and easy to miss (e.g. if you forget to book before midnight, you don't get lunch).
- MealBooker runs on your Android device as an **official Accessibility Service** to automatically open PROGRES, log into your student account, navigate to University Services, and confirm your meal ticket according to your weekly agenda.

---

## 🚀 Key Features

1. **Weekly Agenda Planner (البرنامج الأسبوعي)**:
   - Modern Material 3 cards for all 7 days of the week.
   - Individual toggles for **Breakfast (فطور)**, **Lunch (غداء)**, and **Dinner (عشاء)**.
   - Pre-configured with the default student schedule: Lunch enabled Mon–Thu.

2. **One-Click Instant Test (Auto-Book Now)**:
   - Tap "Auto-Book Now" on the Agenda screen to test the automation immediately while watching the phone perform the steps.

3. **Background Daily Automation**:
   - Uses Android `AlarmManager` with exact alarms to wake up the assistant at your chosen time (default: `00:05 AM`).
   - Automatically books the new day as soon as it unlocks.

4. **Security & Privacy**:
   - Stores your registration number and password in **Android Keystore `EncryptedSharedPreferences`**.
   - Completely local — zero network requests to third-party servers. All interactions happen on-device directly with your installed PROGRES app.

5. **Booking History**:
   - Detailed logs of all successful and pending reservations with timestamps and status indicators.

---

## 📱 How It Works (Step-by-Step UI Automation)

```
[Alarm/Trigger] 
   └── Launches app.progres.webetu
         ├── 1. Fills Student ID & Password -> Clicks "تسجيل الدخول"
         ├── 2. Detects 2FA prompt -> Clicks "لاحقاً" (Later)
         ├── 3. On Home -> Clicks "خدمات جامعية" (University Services)
         ├── 4. On Services -> Clicks "الإطعام" (Meals / Catering)
         └── 5. On Booking Screen:
                  ├── Selects target Date card (Mon/Tue/Wed)
                  ├── Selects Meal ("الغداء" or specified meal)
                  ├── Selects Restaurant
                  ├── Clicks "تأكيد" (Confirm)
                  └── Posts notification: "✅ MealBooker: Reservation Confirmed!"
```

---

## 🛠️ Building & Installing

### Method 1: One-Click Script (Recommended)
Run the script located in the root directory:
```powershell
.\build_and_install.bat
```
This compiles the debug APK and prompts to install it directly to any connected phone via ADB.

### Method 2: Manual Gradle Build
```powershell
cd MealBooker
& "C:\Users\Mouaadh\.gradle\wrapper\dists\gradle-8.10.2-bin\a04bxjujx95o3nb99gddekhwo\gradle-8.10.2\bin\gradle.bat" assembleDebug
```
The output APK is generated at:
`MealBooker/app/build/outputs/apk/debug/app-debug.apk`

---

## ⚙️ Initial Phone Setup

1. **Install the APK** on your phone.
2. Open **MealBooker** and switch to the **Settings** tab:
   - Enter your PROGRES **Registration Number (رقم التسجيل)**.
   - Enter your **Password (كلمة المرور)**.
   - Tap **Save Credentials**.
3. **Enable Accessibility Permission**:
   - Go to Android **Settings** → **Accessibility** (إمكانية الوصول) → **Downloaded apps** (التطبيقات التي تم تنزيلها).
   - Turn on **MealBooker Auto-Booking Assistant**.
4. **Disable Battery Saver (Optional, Recommended)**:
   - On the Settings tab, tap **Whitelist from Battery Saver** so your device can wake up at midnight to execute the booking without being put to sleep by the OS.
