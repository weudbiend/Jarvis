# Keep Android entry points that the OS instantiates by name.
-keep class uz.jarvis.core.accessibility.JarvisAccessibilityService { *; }
-keep class uz.jarvis.core.notifications.JarvisNotificationListenerService { *; }
-keep class uz.jarvis.core.voice.JarvisVoiceInteractionService { *; }
-keep class uz.jarvis.core.voice.JarvisVoiceInteractionSessionService { *; }
-keep class uz.jarvis.core.voice.JarvisAssistantForegroundService { *; }

# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class uz.jarvis.** {
    *** Companion;
}
-keepclasseswithmembers class uz.jarvis.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Retrofit / OkHttp
-dontwarn okhttp3.**
-dontwarn retrofit2.**
-keepattributes Signature, Exceptions
