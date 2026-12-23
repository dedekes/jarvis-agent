# OkHttp / Okio ship consumer rules; keep platform-specific bits safe.
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
# Markwon renders via reflection-free spans; keep its public API.
-keep class io.noties.markwon.** { *; }
