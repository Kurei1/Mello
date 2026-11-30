# MealBooker: AI-Readiness Rules

Decision (2026-11-18): finish the core app first, but build every feature AI-ready.
The on-device AI (voice pack downloaded from a GitHub release by user choice) is added later.

## Future AI pack (`ai-voice-pack.zip`, not built yet)
- Ears: moonshine-tiny-ar (~45 MB), offline speech to text (Arabic/French)
- Brain: functiongemma-270m (~290 MB), text to JSON action
- Tongue: Android TextToSpeech (optional piper voice ~60 MB)
- Runs fully on-device. The download is the only network call. Nothing is ever uploaded.

## Rules for all code
1. **Single action layer** (`actions/`). UI, scheduler, notifications and the future AI call the same named actions. No booking logic inside screens.
2. **AI-callable actions**: simple typed params (enums for meals, ISO dates or `sun..sat`), structured results (`success`, `message`, `data`), validation inside the action.
3. **Data readable without UI**: schedules, bookings, restaurants and history are queryable through repository functions.
4. **Language-neutral core**: logic uses codes, not display strings. Restaurant names are stored exactly as read from PROGRES.
5. **Safety**: real-world actions support `requiresConfirmation`. The single-use token rule stays (nothing auto-runs when PROGRES opens).
6. **No AI dependencies yet**: just leave room for an "AI Assistant" settings section.

## Planned actions
start_booking, stop_booking, book_now, auto_login, change_meal, set_restaurant,
list_today, list_bookings, set_booking_window, snooze_reminder, get_status, open_calibration
