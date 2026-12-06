# NanoHTTPD
-keep class fi.iki.elonen.** { *; }
-dontwarn fi.iki.elonen.**
# MediaPipe LLM Inference (native JNI bindings)
-keep class com.google.mediapipe.** { *; }
-dontwarn com.google.mediapipe.**
# WebView JS bridge (chat renderer)
-keepattributes JavascriptInterface
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }
# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.shishir.modelbridge.**$$serializer { *; }
-keepclassmembers class com.shishir.modelbridge.** { *** Companion; }
-keepclasseswithmembers class com.shishir.modelbridge.** { kotlinx.serialization.KSerializer serializer(...); }