plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.hermes.mobile"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "app.hungnguyen.hermes"
        minSdk = 26
        targetSdk = 36
        versionCode = providers.gradleProperty("VERSION_CODE").get().toInt()
        versionName = providers.gradleProperty("VERSION_NAME").get()
    }

    fun releaseSigningProp(name: String, trimValue: Boolean = true): String? =
        providers.gradleProperty(name).orElse(providers.environmentVariable(name))
            .orNull?.let { if (trimValue) it.trim() else it }?.takeIf { it.isNotEmpty() }

    val releaseSigningProps = mapOf(
        "HERMES_RELEASE_STORE_FILE" to releaseSigningProp("HERMES_RELEASE_STORE_FILE"),
        "HERMES_RELEASE_STORE_PASSWORD" to releaseSigningProp("HERMES_RELEASE_STORE_PASSWORD", trimValue = false),
        "HERMES_RELEASE_KEY_ALIAS" to releaseSigningProp("HERMES_RELEASE_KEY_ALIAS"),
        "HERMES_RELEASE_KEY_PASSWORD" to releaseSigningProp("HERMES_RELEASE_KEY_PASSWORD", trimValue = false),
    )
    val presentSigningKeys = releaseSigningProps.filterValues { it != null }.keys
    if (presentSigningKeys.isNotEmpty() && presentSigningKeys.size < releaseSigningProps.size) {
        val missing = releaseSigningProps.keys - presentSigningKeys
        throw GradleException(
            "Partial release signing config for ${project.path}; missing: ${missing.joinToString(", ")}",
        )
    }
    val hasReleaseSigning = presentSigningKeys.size == releaseSigningProps.size

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(releaseSigningProps.getValue("HERMES_RELEASE_STORE_FILE")!!)
                storePassword = releaseSigningProps.getValue("HERMES_RELEASE_STORE_PASSWORD")!!
                keyAlias = releaseSigningProps.getValue("HERMES_RELEASE_KEY_ALIAS")!!
                keyPassword = releaseSigningProps.getValue("HERMES_RELEASE_KEY_PASSWORD")!!
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            } else {
                // Must match :app signing key and applicationId for Wear OS Data Layer.
                logger.warn("WARNING: Release signing properties not set for ${project.path}; falling back to debug signing.")
                signingConfig = signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

dependencies {
    implementation(project(":core:protocol"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.play.services.wearable)
    implementation(libs.tink.android)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.core)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    implementation(libs.zxing.core)

    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
}
