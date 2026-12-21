import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.jvm.toolchain.JavaToolchainService

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

fun requiredVersionProp(name: String): String =
    providers.gradleProperty(name).orNull?.trim()?.takeIf { it.isNotEmpty() }
        ?: throw GradleException(
            "Gradle property $name is not set for ${project.path}. " +
                "Check android/gradle.properties or pass -P$name=<value>.",
        )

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
        resValues = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

// A static shortcut cannot use manifest placeholders, so the target package comes from a generated
// string resource. It follows the applicationId of each variant, including any suffix.
androidComponents {
    onVariants { variant ->
        variant.resValues.put(
            variant.makeResValueKey("string", "shortcut_target_package"),
            com.android.build.api.variant.ResValue(variant.applicationId.get(), null),
        )
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

// Robolectric SDK 36 and multiplatform-markdown-renderer-m3 (class file 65.0) require JDK 21 at test runtime.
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
    implementation(libs.room.runtime)
    ksp(libs.room.compiler)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.play.services.wearable)
    implementation(libs.tink.android)
    implementation(libs.androidx.browser)
    implementation(libs.work.runtime.ktx)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.adaptive)
    implementation(libs.compose.material3.adaptive.navigation.suite)
    implementation(libs.compose.material3.adaptive.layout)
    implementation(libs.compose.material3.adaptive.navigation)
    implementation(libs.androidx.window)
    implementation(libs.compose.material.icons.core)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.markdown.renderer.m3)
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)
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
    testImplementation(libs.turbine)
    testImplementation(libs.androidx.window.testing)
    testImplementation(libs.work.testing)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
}
