# Android R8 rules for WebModel-KMP (kotlinx.serialization generated serializers)

-keepattributes *Annotation*, InnerClasses

# kotlinx.serialization
-dontnote kotlinx.serialization.AnnotationsKt
-keep,includedescriptorclasses class com.webmodel.bridge.**$$serializer { *; }
-keepclassmembers class com.webmodel.bridge.** {
    *** Companion;
}
-keepclasseswithmembers class com.webmodel.bridge.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Coroutines debug metadata
-dontwarn kotlinx.coroutines.debug.**
