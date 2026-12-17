# Pure Clicker R8 rules
-dontwarn kotlin.**
-keepattributes *Annotation*

# Shizuku API, Provider & UserService
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keep class com.pure.clicker.shizuku.** { *; }
-keep public class * extends rikka.shizuku.ShizukuProvider { public <init>(); }
