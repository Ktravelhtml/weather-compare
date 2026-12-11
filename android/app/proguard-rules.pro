# SoraKurabe Release R8 / ProGuard rules
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep class app.sorakurabe.data.** { *; }
-dontwarn org.json.**
-keep class org.maplibre.android.** { *; }
-dontwarn org.maplibre.android.**
