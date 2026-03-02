# ========================================
# WAREHOUSE APP - ЗАЩИТА КОДА
# ========================================

# Оптимизация
-optimizationpasses 5
-dontusemixedcaseclassnames
-dontskipnonpubliclibraryclasses
-dontpreverify
-verbose

# Обфускация - максимальная
-repackageclasses ''
-allowaccessmodification
-overloadaggressively

# Удаление логов и debug информации
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int i(...);
    public static int w(...);
    public static int d(...);
    public static int e(...);
}

# Удаление System.out
-assumenosideeffects class java.io.PrintStream {
    public void println(...);
    public void print(...);
}

# ========================================
# KOTLIN
# ========================================
-dontwarn kotlin.**
-keep class kotlin.Metadata { *; }
-keepclassmembers class kotlin.Metadata {
    public <methods>;
}

# ========================================
# FIREBASE
# ========================================
-keep class com.google.firebase.** { *; }
-keep class com.google.android.gms.** { *; }
-dontwarn com.google.firebase.**
-dontwarn com.google.android.gms.**

# Firebase Database models
-keepclassmembers class com.example.warehouseapp.** {
    *;
}

# ========================================
# GLIDE
# ========================================
-keep public class * implements com.bumptech.glide.module.GlideModule
-keep class * extends com.bumptech.glide.module.AppGlideModule { <init>(...); }
-keep public enum com.bumptech.glide.load.ImageHeaderParser$** { **[] $VALUES; public *; }
-dontwarn com.bumptech.glide.**

# ========================================
# APACHE POI (Excel)
# ========================================
-dontwarn org.apache.poi.**
-dontwarn org.apache.xmlbeans.**
-dontwarn org.apache.commons.**
-dontwarn javax.xml.**
-dontwarn org.openxmlformats.**
-dontwarn org.etsi.**
-dontwarn org.w3.**
-dontwarn com.microsoft.**
-dontwarn org.slf4j.**

-keep class org.apache.poi.** { *; }
-keep class org.apache.xmlbeans.** { *; }
-keep class org.openxmlformats.** { *; }

# ========================================
# ANDROID
# ========================================
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Application
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.content.ContentProvider
-keep public class * extends androidx.fragment.app.Fragment

# Views
-keep public class * extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
    public void set*(...);
}

# Parcelable
-keepclassmembers class * implements android.os.Parcelable {
    public static final android.os.Parcelable$Creator CREATOR;
}

# Serializable
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}

# R class
-keepclassmembers class **.R$* {
    public static <fields>;
}

# ========================================
# ЗАЩИТА ОТ ДЕКОМПИЛЯЦИИ
# ========================================

# Скрываем имена исходных файлов
-renamesourcefileattribute SourceFile
-keepattributes SourceFile,LineNumberTable

# Убираем информацию о внутренних классах
-keepattributes InnerClasses
-keepattributes EnclosingMethod

# Защита строк (частичная)
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# ========================================
# ДОПОЛНИТЕЛЬНАЯ ОБФУСКАЦИЯ
# ========================================

# Переименование пакетов
-flattenpackagehierarchy

# Агрессивное переименование
-useuniqueclassmembernames