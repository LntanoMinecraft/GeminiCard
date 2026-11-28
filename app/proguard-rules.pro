# Keep WebView JavaScriptInterface bridge classes and methods
-keepattributes *Annotation*
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep public class com.example.renderer.CardHtmlBridge$JsCallback {
    public *;
}

# Keep kotlinx.serialization generated serializers and models
-keepattributes Signature, InnerClasses, EnclosingMethod
-keep,includedescriptorclasses class com.example.model.**$$serializer { *; }
-keepclassmembers class com.example.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.example.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
