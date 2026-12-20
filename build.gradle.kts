plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.skie) apply false
}

// Plan TD Phase 1: every module's unit tests under one name, for tools/dev/verify.sh and CI.
// `./gradlew verifyTests` runs them all; `./gradlew :core:store:verifyTests` runs one module's.
subprojects {
    tasks.register("verifyTests") {
        group = "verification"
        description = "This module's unit tests (JVM, Android host, KMP jvm), as verify.sh runs them."
        dependsOn(tasks.matching { it.name in setOf("test", "testAndroidHostTest", "jvmTest") })
    }
}
