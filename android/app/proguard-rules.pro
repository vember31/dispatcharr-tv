# Keep kotlinx.serialization generated serializers for app DTOs.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class xyz.vember31.tv.data.**$$serializer { *; }
-keepclassmembers class xyz.vember31.tv.data.** {
    *** Companion;
}
-keepclasseswithmembers class xyz.vember31.tv.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# OkHttp / Okio
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Media3 optionally references extension renderers not bundled in this app.
-dontwarn androidx.media3.**
