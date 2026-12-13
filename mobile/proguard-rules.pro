# kotlinx.serialization (protocol DTOs + mobile GatewayProfile)
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class com.hermes.watch.protocol.**, com.hermes.mobile.** {
    *** Companion;
}
-keepclasseswithmembers class com.hermes.watch.protocol.**, com.hermes.mobile.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.hermes.watch.protocol.**$$serializer { *; }
-keep,includedescriptorclasses class com.hermes.mobile.**$$serializer { *; }

# Note: Room (persistence PR) and Glance (widget PR) land separately and bundle their own
# consumer ProGuard rules inside their AARs; add module-specific keep rules if reflection is added.

# OkHttp
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
