# Project-specific R8/ProGuard rules for release builds.

# GeckoView calls into Java from native code through JNI and registers native methods
# by name. R8 cannot see those calls, so it can rename or remove them. A release-only
# crash in the browser engine is the usual symptom. Keep the whole engine package.
-keep class org.mozilla.geckoview.** { *; }
-keep class org.mozilla.gecko.** { *; }
-dontwarn org.mozilla.geckoview.**
-dontwarn org.mozilla.gecko.**
-keepclasseswithmembernames class * {
    native <methods>;
}

# Add further rules only when a release-only crash shows a class that R8 removed or renamed.
# Verify each rule with the release install check in .github/scripts/android-emulator-smoke.sh.
