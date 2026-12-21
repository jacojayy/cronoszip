-keep class herz.cronos.utility.engine.NativeBridge { *; }
-keep class herz.cronos.utility.engine.NativeEventCallback { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

-keepclassmembers class rikka.shizuku.Shizuku { *; }

-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class herz.cronos.utility.data.**$$serializer { *; }
-keep @kotlinx.serialization.Serializable class herz.cronos.utility.data.** { *; }
-keepclassmembers class herz.cronos.utility.data.** {
    *** Companion;
}
-keepclasseswithmembers class herz.cronos.utility.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-dontwarn org.apache.commons.net.**
-keep class org.apache.commons.net.ftp.FTPFileEntryParser { *; }
-keep class org.apache.commons.net.ftp.parser.** { *; }

-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

-dontwarn com.android.apksig.**
-keep class com.android.apksig.** { *; }
