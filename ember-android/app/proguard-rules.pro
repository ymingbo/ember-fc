# ------------------------------------------------------------------------
# Ember FC 安卓版 R8/ProGuard 规则（P1-8，2026-12-24 开启混淆后新增）
#
# 先生拍板：release 变体开混淆。混淆会改类名/方法名，下面这些必须保住，
# 否则轻则功能失效、重则 JNI 符号对不上直接 UnsatisfiedLinkError。
# ------------------------------------------------------------------------

# ---- 1. JNI：native 方法名是「Java_<包>_<类>_<方法>」按字面绑定的 ----
#      类名、包名、方法名任何一个被改，符号就对不上了。
-keep class com.ymingbo.ember.EmberNative { *; }
-keepnames class com.ymingbo.ember.EmberNative
#      JNI 层也可能按名字回调 Java（目前没有 FindClass，仍保险起见保留）
-keepclasseswithmembernames class * {
    native <methods>;
}

# ---- 2. Android 入口（Manifest / 系统按名字找）----
-keep class com.ymingbo.ember.MainActivity { *; }
-keepclasseswithmembers class * {
    public static void main(java.lang.String[]);
}

# ---- 3. Compose（运行时按类名/反射找，AAR 有自带规则，这里补基础）----
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations,
               RuntimeInvisibleAnnotations, RuntimeInvisibleParameterAnnotations
-keepattributes Signature
-keepattributes InnerClasses
-keepattributes EnclosingMethod
-keepattributes SourceFile, LineNumberTable
-dontwarn androidx.compose.**

# ---- 4. Kotlin ----
-keepattributes *Annotation*
-keep class kotlin.Metadata { *; }
-keepclassmembers class **$WhenMappings {
    <fields>;
}
-keepclassmembers class kotlin.Lazy {
    <fields>;
}
-dontwarn kotlin.**

# ---- 5. OkHttp / 协程（裕兴联网用）----
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn kotlinx.coroutines.**
-keep class kotlinx.coroutines.** { *; }

# ---- 6. 反射读取 BuildConfig 的版本号（关于弹窗）----
-keep class com.ymingbo.ember.BuildConfig { *; }

# ---- 7. 3D 电视渲染管线（2026-12-24 v1.5.2 黑屏事故）----
#      事故现象：release(混淆) 变体下切 3D 电视全黑，2D 正常、声音正常。
#      根因：R8 把 GlProgram 的 companion 静态方法（loadFromAssets / compile /
#      ensureFragmentPrecision）当作未用代码裁掉 —— dex 里 TvRenderer 仍调
#      `w1.d.i(assets, "sharpen")`，但 w1.d 里已经找不到 loadFromAssets 实现，
#      7 个着色器一个都装不上，TvRenderer.init() 直接失败。
#      这条路径不经过反射，R8 的静态分析没看出「assets 文件名」与「方法引用」
#      之间的关联，于是把它们删了。整组 3D 相关类全部 -keep 兜住。
-keep class com.ymingbo.ember.GlProgram { *; }
-keep class com.ymingbo.ember.GlProgram$Companion { *; }
-keep class com.ymingbo.ember.TvRenderer { *; }
-keep class com.ymingbo.ember.TvRenderer$PanelHit { *; }
-keep class com.ymingbo.ember.TvMesh { *; }
-keep class com.ymingbo.ember.TvMesh$Companion { *; }
-keep class com.ymingbo.ember.TvPanelMesh { *; }
-keep class com.ymingbo.ember.PanelMeshGpu { *; }
-keep class com.ymingbo.ember.EglCore { *; }
-keep class com.ymingbo.ember.GlFbo { *; }
-keep class com.ymingbo.ember.GlFbo$Companion { *; }
-keepclassmembers class com.ymingbo.ember.** {
    public static ** loadFromAssets(...);
    public static ** compile(...);
}
