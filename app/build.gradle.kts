plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.hermes.watch"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "app.hungnguyen.hermes"
        minSdk = 33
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
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.guava)
    implementation(libs.kotlinx.coroutines.play.services)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material.icons.core)
    implementation(libs.wear.compose.material3)
    implementation(libs.wear.compose.foundation)
    implementation(libs.wear.compose.navigation)
    implementation(libs.wear.compose.ui.tooling)
    implementation(libs.wear.input)
    implementation(libs.wear.remote.interactions)
    implementation(libs.play.services.wearable)

    implementation(libs.wear.tiles)
    implementation(libs.wear.protolayout)
    implementation(libs.wear.protolayout.material3)
    implementation(libs.wear.protolayout.expression)
    implementation(libs.wear.complications.data.source.ktx)
    implementation(libs.androidx.concurrent.futures.ktx)
    implementation(libs.guava)

    implementation(libs.tink.android)

    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.wear.tiles.testing)
}
