# Xplor R8 / ProGuard Rules
-dontwarn org.apache.commons.compress.**
-dontwarn org.tukaani.xz.**
-dontwarn net.lingala.zip4j.**
-dontwarn com.github.junrar.**
-dontwarn java.awt.**
-dontwarn javax.naming.**
-dontwarn javax.xml.**
-dontwarn org.w3c.dom.**
-dontwarn org.slf4j.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**

# Preserve Firebase / Play Services / ML Kit reflection entry points
-keepattributes Signature,InnerClasses,EnclosingMethod
-keepattributes *Annotation*

-keepclassmembers class * {
    @com.google.firebase.database.PropertyName <fields>;
    @com.google.firebase.database.PropertyName <methods>;
}

# Preserve Archive library codecs loaded via reflection
-keep class org.apache.commons.compress.archivers.** { *; }
-keep class org.apache.commons.compress.compressors.** { *; }
-keep class com.github.junrar.** { *; }
-keep class net.lingala.zip4j.** { *; }

# Keep crash diagnostics readable without bloating binary
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
