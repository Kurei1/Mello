# Proguard / R8 rules for MealBooker

# Keep Android components & WorkManager workers
-keep class com.mealbooker.app.service.ProgresAccessibilityService { *; }
-keep class com.mealbooker.app.service.CalibrationOverlayService { *; }
-keep class com.mealbooker.app.service.BookingAlarmReceiver { *; }
-keep class com.mealbooker.app.service.MismatchActionReceiver { *; }
-keep class com.mealbooker.app.service.NetworkRetryWorker { *; }
-keep class com.mealbooker.app.service.RemoteNotifSyncWorker { *; }

# Keep Room entities & feedback models
-keep class com.mealbooker.app.data.model.** { *; }
-keep class com.mealbooker.app.data.feedback.** { *; }
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**

# Keep Tink / EncryptedSharedPreferences crypto classes
-keep class com.google.crypto.tink.** { *; }
-dontwarn com.google.crypto.tink.**
-dontwarn javax.annotation.**
-dontwarn org.joda.time.**
