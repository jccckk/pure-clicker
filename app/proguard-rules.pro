# Pure Clicker R8 rules
-dontwarn kotlin.**
-keepattributes *Annotation*

# Shizuku API, Provider, AIDL & Privileged UserService (without keeping unused R/BuildConfig classes)
-keep class moe.shizuku.** { *; }
-keep class rikka.shizuku.Shizuku { *; }
-keep class rikka.shizuku.Shizuku$* { *; }
-keep class rikka.shizuku.ShizukuApiConstants { *; }
-keep class rikka.shizuku.ShizukuBinderWrapper { *; }
-keep class rikka.shizuku.ShizukuProvider { *; }
-keep class rikka.shizuku.ShizukuRemoteProcess { *; }
-keep class rikka.shizuku.ShizukuServiceConnection* { *; }
-keep class rikka.shizuku.ShizukuSystemProperties { *; }
-keep class rikka.shizuku.SystemServiceHelper { *; }
-keep public class * extends rikka.shizuku.ShizukuProvider { public <init>(); }
-keep class com.pure.clicker.shizuku.IShizukuClickService { *; }
-keep class com.pure.clicker.shizuku.IShizukuClickService$* { *; }
-keep class com.pure.clicker.shizuku.ShizukuClickUserService { public <init>(...); *; }
