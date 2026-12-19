# ShiftWake Alarm release shrinking rules.
# Manifest components (activities, services, receivers) are kept by AAPT's generated rules.

# Room: entities, DAOs and the generated database implementation are reached by reflection/name.
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keep @androidx.room.Dao interface *
-dontwarn androidx.room.paging.**

# kotlinx.serialization: backup file models and their generated serializers.
-keepattributes Signature, *Annotation*, InnerClasses, EnclosingMethod
-dontnote kotlinx.serialization.**
-keepclassmembers class uk.wardy.shiftwake.backup.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class uk.wardy.shiftwake.backup.**$$serializer { *; }
-keepclasseswithmembers class uk.wardy.shiftwake.backup.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Glance: the widget receiver and provider are instantiated by name from the manifest/AppWidgetManager.
-keep class * extends androidx.glance.appwidget.GlanceAppWidget { *; }
-keep class * extends androidx.glance.appwidget.GlanceAppWidgetReceiver { *; }
-keep class uk.wardy.shiftwake.widget.** { *; }

# ML Kit text recognition (bundled model) and its Google dependencies.
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_text_common.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**

# PdfBox-Android (tom-roush) loads fonts, glyph lists and crypto classes by name.
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
-keep class com.tom_roush.harmony.** { *; }
-dontwarn com.tom_roush.**
-dontwarn org.bouncycastle.**
-dontwarn com.gemalto.jp2.**
-dontwarn javax.xml.stream.**

# App entry points reached through PendingIntents and the Application class.
-keep class uk.wardy.shiftwake.ShiftWakeApp { *; }
-keep class uk.wardy.shiftwake.alarm.** { *; }
-keep class uk.wardy.shiftwake.ring.** { *; }
-keep class uk.wardy.shiftwake.backup.*Receiver { *; }

# Updates: the release JSON models (kotlinx.serialization) and the WorkManager worker, created by class name.
-keepclassmembers class uk.wardy.shiftwake.core.update.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class uk.wardy.shiftwake.core.update.**$$serializer { *; }
-keepclasseswithmembers class uk.wardy.shiftwake.core.update.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class uk.wardy.shiftwake.update.UpdateWorker { *; }
-keep class uk.wardy.shiftwake.update.InstallResultReceiver { *; }
