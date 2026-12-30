-keep class studio.audio.NativeAudio {
    *;
}

-keepclasseswithmembernames class * {
    native <methods>;
}

-keep class com.arthenica.ffmpegkit.** {
    *;
}

-keep class com.arthenica.smartexception.** {
    *;
}

-dontwarn com.arthenica.**

-keep class com.yausername.youtubedl_android.** { *; }
# yt-dlp unpacks Python with ExtraFieldUtils, which constructs ZIP fields via reflection.
-keep,allowobfuscation class org.apache.commons.compress.archivers.zip.** implements org.apache.commons.compress.archivers.zip.ZipExtraField {
    public <init>();
}
-keep class com.fasterxml.jackson.** { *; }
-keepattributes Signature
-keepattributes *Annotation*

-dontwarn java.beans.ConstructorProperties
-dontwarn java.beans.Transient
-dontwarn org.w3c.dom.bootstrap.DOMImplementationRegistry
-dontwarn com.fasterxml.jackson.**
