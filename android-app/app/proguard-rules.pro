# Keep kotlinx.serialization generated serializers and models
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.sleeppulse.app.**$$serializer { *; }
-keepclassmembers class com.sleeppulse.app.** { *** Companion; }
-keepclasseswithmembers class com.sleeppulse.app.** { kotlinx.serialization.KSerializer serializer(...); }
-keep class com.sleeppulse.app.domain.model.** { *; }
-keep class com.sleeppulse.app.data.backup.** { *; }
-keep class com.sleeppulse.app.data.prefs.AppUserSettings { *; }
-keep class com.sleeppulse.app.data.remote.GeminiAdvisorService$* { *; }

# Keep Android entrypoints, Room, WorkManager, Glance
-keep class com.sleeppulse.app.worker.** { *; }
-keep class com.sleeppulse.app.data.local.** { *; }
-keep class com.sleeppulse.app.widget.** { *; }
-keep class com.sleeppulse.app.audio.NightAudioMonitorService { *; }
-keep class com.sleeppulse.app.SleepPulseApp { *; }
-keep class com.sleeppulse.app.MainActivity { *; }

# Keep LiteRT / TFLite JNI bindings
-keep class org.tensorflow.lite.** { *; }
-keep class com.google.ai.edge.litert.** { *; }
-dontwarn org.tensorflow.lite.**
-dontwarn com.google.ai.edge.litert.**
