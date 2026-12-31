# Keep Kotlinx Serialization models for stroke persistence
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.oretan.app.data.**$$serializer { *; }
-keepclassmembers class com.oretan.app.data.** {
    *** Companion;
}
-keepclasseswithmembers class com.oretan.app.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}
