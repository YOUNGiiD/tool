# Keep Kotlinx Serialization models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.youngiid.quizlens.domain.model.**$$serializer { *; }
-keepclassmembers class com.youngiid.quizlens.domain.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.youngiid.quizlens.domain.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
