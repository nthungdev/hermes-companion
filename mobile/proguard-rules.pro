# kotlinx.serialization: the library's consumer rules (kotlinx-serialization-common.pro) already keep
# Companion fields and serializer() for every @Serializable class (GatewayProfile here, protocol DTOs in
# :core:protocol), so no package-wide keep rules are needed. Add class-specific rules only for reflection.
-keepattributes InnerClasses

# Note: Room (persistence PR) and Glance (widget PR) land separately and bundle their own
# consumer ProGuard rules inside their AARs; add module-specific keep rules if reflection is added.

# OkHttp
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
