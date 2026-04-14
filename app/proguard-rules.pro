# ─────────────────────────────────────────────────────────────────────────────
# ProGuard / R8 rules for OpenClaw AI Agent
# ─────────────────────────────────────────────────────────────────────────────

# ── LiteRT-LM ────────────────────────────────────────────────────────────────
# Keep the entire runtime — it uses reflection and JNI internally.
-keep class com.google.ai.edge.litertlm.** { *; }
-dontwarn com.google.ai.edge.litertlm.**

# ── Our own app classes ───────────────────────────────────────────────────────
# Keep tool annotation classes (called reflectively by LiteRT-LM)
-keepattributes *Annotation*
-keepattributes RuntimeVisibleAnnotations
-keepattributes RuntimeInvisibleAnnotations

# Keep AndroidToolSet methods (called reflectively by LiteRT-LM)
-keepclassmembers class com.example.aiagent.tools.AndroidToolSet {
    @com.google.ai.edge.litertlm.Tool *;
}

# Keep data / model classes used across the app
-keep class com.example.aiagent.ui.ChatMessage { *; }
-keep class com.example.aiagent.ToolResult { *; }
-keep class com.example.aiagent.ParsedIntent { *; }

# Keep the accessibility service (loaded by the OS via XML config — not by our code)
-keep class com.example.aiagent.AIAgentAccessibilityService { *; }

# Keep activities / services registered in AndroidManifest
-keep class com.example.aiagent.MainActivity { *; }
-keep class com.example.aiagent.PermissionOnboardingActivity { *; }

# ── AndroidX / Jetpack ───────────────────────────────────────────────────────
-keep class androidx.viewbinding.** { *; }
-keepclassmembers class * implements androidx.viewbinding.ViewBinding {
    public static ** inflate(android.view.LayoutInflater);
    public static ** inflate(android.view.LayoutInflater, android.view.ViewGroup, boolean);
    public static ** bind(android.view.View);
}

# ── Kotlin ────────────────────────────────────────────────────────────────────
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
-dontwarn kotlinx.coroutines.**
-keepclassmembers class **$WhenMappings { *; }
-keepclassmembers class kotlin.Metadata { *; }

# ── General Android safety rules ─────────────────────────────────────────────
# Keep Parcelable implementations
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}
# Keep enum methods (used by Material components, etc.)
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
