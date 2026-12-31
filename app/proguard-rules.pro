# ALAD Mobile R8 / ProGuard Rules

# Keep @Keep annotated classes and members (e.g., ShizukuAudioCaptureService)
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}

# Shizuku privileged UserService (instantiated via reflection in UID 2000 process)
-keep class com.alad.app.core.audio.shizuku.ShizukuAudioCaptureService {
    public <init>();
    public <init>(android.content.Context);
    *;
}

# AIDL Binder interface, Stub, Proxy, and Parcelable descriptors
-keep class com.alad.app.core.audio.shizuku.IShizukuAudioCapture { *; }
-keep class com.alad.app.core.audio.shizuku.IShizukuAudioCapture$* { *; }

# Shizuku SDK & Provider
-keep class rikka.shizuku.** { *; }
-dontwarn rikka.shizuku.**

# OkHttp / Okio optional platform TLS providers
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
