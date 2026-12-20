# Keep native methods
-keepclassmembers class * {
    native <methods>;
}

# Keep classes that are used as a parameter type of methods that are also marked as keep
# to preserve changing those methods' signature.
-keep class helium314.keyboard.latin.dictionary.Dictionary
-keep class helium314.keyboard.latin.NgramContext
-keep class helium314.keyboard.latin.makedict.ProbabilityInfo

# after upgrading to gradle 8, stack traces contain "unknown source"
-keepattributes SourceFile,LineNumberTable
-dontobfuscate

# ML Kit Digital Ink Recognition, Firebase Components, DataTransport, Room & WorkManager (R8 full-mode safe)
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
    *;
}
-keep class * extends androidx.room.RoomDatabase {
    public <init>();
    *;
}
-keep class androidx.work.impl.WorkDatabase_Impl {
    *;
}
-keep class * extends androidx.work.ListenableWorker {
    public <init>(...);
    *;
}
-keep class * extends androidx.work.InputMerger {
    public <init>();
    *;
}
-keep class * implements androidx.startup.Initializer {
    public <init>();
    *;
}
-keep class * implements com.google.android.datatransport.runtime.backends.BackendFactory {
    public <init>();
    *;
}
-keep class com.google.mlkit.common.internal.** { *; }
-keep class com.google.mlkit.vision.digitalink.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_digital_ink.** { *; }
-keep class androidx.dynamicanimation.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
