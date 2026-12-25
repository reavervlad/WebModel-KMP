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

# Playwright browser engine: the driver-bundle jar ships the Node.js driver as
# resources extracted at runtime; keep classes and resources intact.
-keep class com.microsoft.playwright.** { *; }
-dontwarn com.microsoft.playwright.**
-ignorewarnings
