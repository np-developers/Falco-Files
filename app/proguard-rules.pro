# the app is kept as it is (screens are started by name from the manifest, shortcuts and widgets); R8 optimises the libraries around it
-keep class com.fm.files.** { *; }
-keep class com.caverock.androidsvg.** { *; }
-dontwarn com.caverock.androidsvg.**
-keepattributes *Annotation*, SourceFile, LineNumberTable

# archives (v232): the 7-Zip engine and zstd call back into their Java classes by name from native code: R8 must not rename or remove them
-keep class net.sf.sevenzipjbinding.** { *; }
-keep class com.github.luben.zstd.** { *; }
-dontwarn net.sf.sevenzipjbinding.**
# commons-compress and zip4j reach many optional libraries (brotli, xz, asm, osgi ...) that this app does not use
-dontwarn org.apache.commons.compress.**
-dontwarn org.apache.commons.io.**
-dontwarn org.apache.commons.lang3.**
-dontwarn org.apache.commons.codec.**
-dontwarn net.lingala.zip4j.**
-dontwarn org.tukaani.xz.**
-dontwarn org.brotli.**
-dontwarn com.github.luben.zstd.**

# video player (v326): Media3 loads optional decoder extensions by name
-keep class androidx.media3.decoder.** { *; }
-dontwarn androidx.media3.**
