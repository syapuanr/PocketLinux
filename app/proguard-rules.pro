# PocketLinux ProGuard Rules

# Keep native method names
-keepclasseswithmembernames class * {
    native <methods>;
}

# Keep JNI classes
-keep class com.pocketlinux.PtyHelper { *; }

# Apache Commons Compress
-keep class org.apache.commons.compress.** { *; }
-dontwarn org.apache.commons.compress.**

# Keep Kotlin coroutines
-keepclassmembernames class kotlinx.** { volatile <fields>; }
