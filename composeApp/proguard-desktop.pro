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
