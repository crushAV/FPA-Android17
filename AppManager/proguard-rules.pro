# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile
-keep class fun.fpa.utils.axml.** { *; }
-keep class fun.fpa.scope.FPADaemonService { *; }
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-keep class com.android.apksig.**{ *; }

# kotlin.SafePublicationLazyImpl 在 <clinit> 中用 AtomicReferenceFieldUpdater 按字符串 "_value" 反射字段。
# R8 full mode 会重命名字段，导致首次使用 PUBLICATION 模式 lazy 时抛:
#   ExceptionInInitializerError -> NoSuchFieldException: No field _value in class ...
-keep class kotlin.SafePublicationLazyImpl { *; }
