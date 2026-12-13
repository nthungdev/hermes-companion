# kotlinx.serialization: the library's consumer rules (kotlinx-serialization-common.pro) already keep
# Companion fields and serializer() for every @Serializable class in :core:protocol, so no package-wide
# keep rules are needed. Add class-specific rules only for reflection.
-keepattributes InnerClasses
# OkHttp
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
