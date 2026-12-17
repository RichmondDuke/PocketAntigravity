# Keep OkHttp / ZXing / JS interface classes intact
-keepclassmembers class com.agyclient.app.** {
    @android.webkit.JavascriptInterface <methods>;
}
