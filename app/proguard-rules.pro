# App rules. The engine's AAR carries its own consumer rules, which keep the
# JNI methods of dev.aether.Aether (see aether-infer/android/aether/consumer-rules.pro).

# WorkManager builds workers from the class name stored in its database.
-keep class * extends androidx.work.ListenableWorker {
    <init>(android.content.Context, androidx.work.WorkerParameters);
}

# kotlinx.serialization generates nested serializers and companion methods.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keep,includedescriptorclasses class dev.aether.chatapp.**$$serializer { *; }
-keepclassmembers class dev.aether.chatapp.** {
    *** Companion;
}
-keepclasseswithmembers class dev.aether.chatapp.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Rhino loads its own classes by name. The code sandbox is a separate process.
-keep class org.mozilla.javascript.** { *; }
-keep class dev.aether.chatapp.core.agent.CodeSandboxService { *; }
