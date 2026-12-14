# kotlinx.serialization: the library's consumer rules (kotlinx-serialization-common.pro) already keep
# Companion fields and serializer() for every @Serializable class (GatewayProfile here, protocol DTOs in
# :core:protocol), so no package-wide keep rules are needed. Add class-specific rules only for reflection.
-keepattributes InnerClasses

# Room and Glance bundle their own consumer rules. Glance renders the widget through WorkManager,
# which resolves to work-runtime 2.7.1 here. Its rule `-keep class * extends androidx.work.InputMerger`
# keeps the class but not its constructor under R8 full mode, so WorkerWrapper fails with
# "InstantiationException: OverwritingInputMerger has no zero argument constructor" and the widget
# stays on the Glance loading layout. work-runtime 2.10 ships this same rule.
-keepclassmembers class * extends androidx.work.InputMerger { void <init>(); }

# OkHttp
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
