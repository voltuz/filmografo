# Filmografo release rules (R8).

# API models are (de)serialized with kotlinx.serialization; the library ships its own rules,
# these keep our model classes and their generated serializers intact regardless.
-keep class it.filmografo.tv.data.** { *; }
-keepclassmembers class it.filmografo.tv.data.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}

# Media3's DefaultRenderersFactory creates the FFmpeg audio renderer by reflection.
-keep class androidx.media3.decoder.ffmpeg.** { *; }

# OkHttp / Coil optional dependencies that aren't on the classpath.
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
