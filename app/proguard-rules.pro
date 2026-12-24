# ==============================================================================
# Xplor Advanced R8 Optimization Rules (AGP 9.1 / R8 Full Mode)
# ==============================================================================

# 1. Global DEX compression & bytecode optimization
-repackageclasses
-allowaccessmodification
-processkotlinnullchecks remove_message

# 2. Strip debug/verbose/info logging calls in release builds (keep w/e/wtf for diagnostics)
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# 3. Suppress harmless desktop/JVM optional class warnings from archive & ML dependencies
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

# 4. Preserve Firebase / Play Services / ML Kit reflection entry points
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations,RuntimeVisibleTypeAnnotations

-keepclassmembers class * {
    @com.google.firebase.database.PropertyName <fields>;
    @com.google.firebase.database.PropertyName <methods>;
}

# 5. Surgical archive codec keep rules (allows R8 to shrink unused Commons Compress codecs
#    such as Dump/Snappy/Zstd/LZ4/Brotli/Pack200 while keeping 7z coder registry intact)
-keep class org.apache.commons.compress.archivers.sevenz.SevenZMethod { *; }
-keep class org.apache.commons.compress.archivers.sevenz.Coders$* { *; }

# 6. Keep crash stack traces retraceable via R8 mapping.txt without leaking local paths
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
