plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    api(libs.okhttp)
    implementation(libs.okhttp.sse)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.turbine)
}

// Mirror the Android task name so `./gradlew testDebugUnitTest` covers this module too.
tasks.register("testDebugUnitTest") {
    group = "verification"
    description = "Runs the JVM unit tests (alias for test)."
    dependsOn(tasks.named("test"))
}

tasks.processTestResources {
    val fixtures = rootProject.file("../contract")
    from(providers.provider {
        check(fixtures.isDirectory) { "Missing contract fixtures at $fixtures. Check out contract/ alongside android/." }
        fixtures
    }) {
        into("contract")
    }
}
