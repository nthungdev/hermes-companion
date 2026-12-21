import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.jvm.toolchain.JavaToolchainService

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

fun requiredVersionProp(name: String): String =
    providers.gradleProperty(name).orNull?.trim()?.takeIf { it.isNotEmpty() }
        ?: throw GradleException(
            "Gradle property $name is not set for ${project.path}. " +
                "Check android/gradle.properties or pass -P$name=<value>.",
        )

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
        versionCode = requiredVersionProp("VERSION_CODE").let { raw ->
            raw.toIntOrNull()?.takeIf { it > 0 }
                ?: throw GradleException("Gradle property VERSION_CODE must be a positive integer, got '$raw'.")
        }
        versionName = requiredVersionProp("VERSION_NAME")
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
    val allowDebugSigning = providers.gradleProperty("allowDebugSigning")
        .orElse(providers.environmentVariable("HERMES_ALLOW_DEBUG_SIGNING"))
        .orNull?.trim().equals("true", ignoreCase = true)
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
            when {
                hasReleaseSigning -> signingConfig = signingConfigs.getByName("release")
                allowDebugSigning -> {
                    // Must match the other app's signing key and applicationId for Wear OS Data Layer.
                    logger.warn(
                        "WARNING: allowDebugSigning is set and release signing properties are missing for " +
                            "${project.path}; signing the release build with the debug key. Do not distribute this APK.",
                    )
                    signingConfig = signingConfigs.getByName("debug")
                }
                // Otherwise the release variant stays unsigned. The task graph check below fails the build
                // if anything tries to package or install it.
            }
        }
    }

    if (!hasReleaseSigning && !allowDebugSigning) {
        // Inspect the resolved task graph, not the command line, so task abbreviations, installRelease,
        // and tasks that depend on packaging all fail closed. Tests and lint never package the release variant.
        val modulePath = project.path
        val packagesRelease = Regex("^(package|sign|install)\\w*Release(Bundle)?$")
        gradle.taskGraph.whenReady {
            val packaging = allTasks.filter { it.project.path == modulePath && packagesRelease.matches(it.name) }
            if (packaging.isNotEmpty()) {
                throw GradleException(
                    "Release signing properties are not set for $modulePath (${packaging.first().path}). " +
                        "Set HERMES_RELEASE_STORE_FILE, HERMES_RELEASE_STORE_PASSWORD, HERMES_RELEASE_KEY_ALIAS " +
                        "and HERMES_RELEASE_KEY_PASSWORD, or pass -PallowDebugSigning=true to sign with the debug " +
                        "key for local or CI builds.",
                )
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

// Match CI (JDK 21) so Robolectric SDK 36 tests work even when JAVA_HOME points to JDK 17.
val javaToolchains = extensions.getByType<JavaToolchainService>()
tasks.withType<Test>().configureEach {
    javaLauncher.set(
        javaToolchains.launcherFor {
            languageVersion.set(JavaLanguageVersion.of(21))
        },
    )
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
