# Add project specific ProGuard rules here.
# By default, the flags in this file are appended to flags specified
# in /home/natan/dev/android/Sdk/tools/proguard/proguard-android.txt
# You can edit the include path and order by changing the proguardFiles
# directive in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Add any project specific keep options here:

# Keep WebAppInterface methods exposed to WebView JavaScript
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class io.github.buliasz.liturgiahorarum.WebAppInterface {
    public *;
}

# ML Kit code scanner (flavor play): R8 full mode breaks its internal component wiring
# (NullPointerException in GmsBarcodeScanning.getClient in release builds). Keep it as shipped.
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_code_scanner.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_** { *; }
-keep class com.google.android.gms.internal.mlkit_common.** { *; }
-dontwarn com.google.mlkit.**
