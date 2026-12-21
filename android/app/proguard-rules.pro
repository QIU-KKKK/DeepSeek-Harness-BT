-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

# kotlinx.serialization
-keep,includedescriptorclasses class com.qiukkkk.btsearch.model.**$$serializer { *; }
-keepclassmembers class com.qiukkkk.btsearch.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.qiukkkk.btsearch.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class com.qiukkkk.btsearch.model.** { *; }

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
