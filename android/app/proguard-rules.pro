# Dalbit: our own code has no reflection; the manifest keeps its components.
# The Claude SDK brings its own rules (META-INF/proguard/anthropic-java-core.pro).

# Optional classes referenced by OkHttp, Jackson and the SDK's JSON-schema helpers but not used on Android.
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
-dontwarn java.beans.**
# Annotation-only dependency of OpenTelemetry (pulled in by the SDK), absent at run time.
-dontwarn com.google.auto.value.**
