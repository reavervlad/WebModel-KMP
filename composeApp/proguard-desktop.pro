# Desktop release rules (proguard disabled by default; kept for reference).
# kotlinx.serialization generated serializers
-keep,includedescriptorclasses class com.webmodel.bridge.**$$serializer { *; }
-keepclassmembers class com.webmodel.bridge.** {
    *** Companion;
}
-keepclasseswithmembers class com.webmodel.bridge.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-dontwarn org.slf4j.**

# Embedded browser (JCEF via KCEF) — reflection-heavy, keep everything.
-keep class org.cef.** { *; }
-keep class dev.datlag.kcef.** { *; }
-dontwarn org.jogamp.**
-dontwarn com.jogamp.**

# org.cef's offscreen renderer references jogamp GL types that are not on the
# shrinker classpath; we keep all org.cef classes intact and only use the
# heavyweight AWT rendering, so the unresolved descriptors are harmless.
-dontwarn org.cef.**
-dontwarn com.jogamp.**
-dontwarn org.jogamp.**
-ignorewarnings
