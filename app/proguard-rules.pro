# Keep Gson model classes
-keep class com.jarvis.assistant.data.model.** { *; }
-keep class com.jarvis.assistant.artifacts.** { *; }
-keep class com.jarvis.assistant.gmail.AnalyzedThreadItem { *; }
-keep enum com.jarvis.assistant.gmail.EmailCategory { *; }
-keep class com.jarvis.assistant.selfimprove.Observation { *; }
-keepattributes Signature,InnerClasses,EnclosingMethod
-keepattributes *Annotation*

# Preserve Gson TypeToken and anonymous generic subclasses under R8 full mode + -repackageclasses
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken { *; }
-keepclassmembers class * extends com.google.gson.reflect.TypeToken { *; }

# Keep WorkManager worker, receiver, and FileProvider referenced from Manifest/reflection
-keep class com.jarvis.assistant.gmail.GmailWeeklyReportWorker { *; }
-keep class com.jarvis.assistant.gmail.GmailReportRescheduleReceiver { *; }
-keep class com.jarvis.assistant.artifacts.JarvisFileProvider { *; }

# Keep JavascriptInterfaces for WebViews (Cyberpunk Orb & Settings Activity)
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Keep Vosk and JNA native libraries & models
-keep class org.vosk.** { *; }
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { *; }
-keep class net.java.dev.jna.** { *; }
# JNA ships optional desktop AWT bridges that are not present on Android; app code does not use them.
-dontwarn java.awt.**

# Keep Room database models
-keep class androidx.room.** { *; }
-keep class * extends androidx.room.RoomDatabase

# Keep chatbox live-activity & markdown presentation models so release stack traces stay readable
# and data-class copy()/componentN() are not inlined away under R8 full mode.
-keep class com.jarvis.assistant.ui.chat.ActivityChecklist { *; }
-keep class com.jarvis.assistant.ui.chat.ActivityChecklist$* { *; }
-keep class com.jarvis.assistant.ui.chat.MarkdownTypography { *; }
-keep class com.jarvis.assistant.ui.chat.MarkdownTypography$* { *; }

# ── ♪Sukant♪Codes♪ Security Module — keep rules ─────────────────
-keep class com.jarvis.assistant.security.SecurityManager { *; }
-keep class com.jarvis.assistant.security.DeveloperInfo { *; }
-keep class com.jarvis.assistant.security.AppIdentityVerifier { *; }

# Obfuscate everything else aggressively
-optimizationpasses 5
-allowaccessmodification
-repackageclasses 'scodes'

# Remove Log calls in release builds (security: don't leak internals)
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
    public static int i(...);
}

# Classes that Gson saves to / reads from disk by reflection. The field names ARE the file format, so R8 must not rename
# them: otherwise data written by one release can fail to load in the next (names change between builds).
-keep class com.jarvis.assistant.provider.JournalStep { *; }
-keep class com.jarvis.assistant.provider.WorkJournal { *; }
-keep class com.jarvis.assistant.automation.maps.SavedPlace { *; }
-keep class com.jarvis.assistant.tools.tasks.TaskStep { *; }
-keep class com.jarvis.assistant.tools.tasks.TaskRecord { *; }
-keepclassmembers enum com.jarvis.assistant.tools.tasks.** { *; }
-keep class com.jarvis.assistant.creation.** { *; }
-keepclassmembers enum com.jarvis.assistant.creation.** { *; }
-keep class com.jarvis.assistant.tools.files.** { *; }
-keep class com.jarvis.assistant.presentation.** { *; }
-keepclassmembers enum com.jarvis.assistant.presentation.** { *; }
-keep class com.jarvis.assistant.skills.SkillBundle { *; }
-keep class com.jarvis.assistant.skills.SkillPermissionScope { *; }
-keep class com.jarvis.assistant.filesys.FileOrganizerAuditEntry { *; }
-keep class com.jarvis.assistant.tools.browser.** { *; }
-keepclassmembers enum com.jarvis.assistant.tools.browser.** { *; }

# PDF Style Intelligence (PDFBox for Android reads optional codecs by reflection)
-dontwarn com.gemalto.jp2.**
-dontwarn org.apache.pdfbox.**
-dontwarn com.tom_roush.pdfbox.**
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.jarvis.assistant.pdfintel.** { *; }

# Agents Mode (OpenCode) models saved/loaded via Gson reflection
-keep class com.jarvis.assistant.agents.model.** { *; }
-keepclassmembers enum com.jarvis.assistant.agents.model.** { *; }

# Instant Temporary Public Link (sshj + BouncyCastle provider lookup by name)
-keep class org.bouncycastle.** { *; }
-keep class net.schmizz.sshj.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn net.schmizz.sshj.**
-dontwarn org.slf4j.**
# sshj's eddsa references desktop-only sun.security classes on an unused path
-dontwarn sun.security.**
-dontwarn java.awt.**
-dontwarn javax.management.**

# Typography Video Engine & Personal Skill Library
-keep class com.jarvis.assistant.video.** { *; }
-keepclassmembers enum com.jarvis.assistant.video.** { *; }
-keep class com.jarvis.assistant.skills.library.** { *; }
-keepclassmembers enum com.jarvis.assistant.skills.library.** { *; }
-keep class com.jarvis.assistant.ui.skills.SkillLibraryActivity { *; }
