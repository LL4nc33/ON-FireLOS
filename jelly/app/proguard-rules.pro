# Add project specific ProGuard rules here.
# By default, the flags in this file are appended to flags specified
# in /home/joey/android/android-sdk/tools/proguard/proguard-android.txt
# You can edit the include path and order by changing the proguardFiles
# directive in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Add any project specific keep options here:

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

-keep public class * extends android.support.design.widget.CoordinatorLayout$Behavior {
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>();
}

# androidx.webkit 1.10.0 talks to the WebView through these interfaces by
# name. The AAR ships the rules, but the platform build does not read them.
-keep public class org.chromium.support_lib_boundary.* { public *; }
-keepnames public class androidx.webkit.WebViewClientCompat
-keepnames public class androidx.webkit.ProcessGlobalConfig {
    private static final *** sProcessGlobalConfig;
}
# Compile-time annotations and WebViewAssetLoader's use of androidx.core,
# neither of which is needed at run time.
-dontwarn androidx.annotation.**
-dontwarn androidx.core.**
# Helpers for Android 10 and later, only ever called on those versions.
-dontwarn androidx.webkit.internal.ApiHelperFor**
-dontwarn android.webkit.WebViewRenderProcess*
