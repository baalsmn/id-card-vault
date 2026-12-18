# BouncyCastle refers to desktop Java classes it never uses on Android.
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
# Kept readable so crash reports still name the app's own code.
-keep class vault.** { *; }
