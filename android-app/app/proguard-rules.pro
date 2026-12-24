# Keep WebRTC native JNI bindings intact under R8
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**

# Keep JavaScript bridges if WebView invokes any annotated methods
-keepclassmembers class com.agyclient.app.** {
    @android.webkit.JavascriptInterface <methods>;
}

# Keep OkHttp / Okio / Conscrypt optional warnings silent
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Keep AndroidX CameraX and ZXing core
-keep class androidx.camera.** { *; }
-keep class com.google.zxing.** { *; }

# Keep GMS Auth / AccountPicker reflection targets
-keepattributes Signature, InnerClasses, EnclosingMethod
-keep class com.google.android.gms.** { *; }
-dontwarn com.google.android.gms.**

# Keep coroutine stack frames & enums
-keepclassmembers enum com.agyclient.app.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepnames class com.agyclient.app.data.**
