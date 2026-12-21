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
    alias(libs.plugins.test.retry) apply false
}

// Plan TD Phase 1: every module's unit tests under one name, for tools/dev/verify.sh and CI.
// `./gradlew verifyTests` runs them all; `./gradlew :core:store:verifyTests` runs one module's.
subprojects {
    // On CI only, a failed test runs again, up to twice: the Robolectric + Media3 tests that drive an auto-advancing
    // fake clock lose races on a slow runner (three different ones failed in two runs, 2026-12-20). A real bug fails all
    // three times; a test that passes on a retry is still listed in the report as flaky, to fix.
    apply(plugin = "org.gradle.test-retry")
    tasks.withType<Test>().configureEach {
        extensions.configure<org.gradle.testretry.TestRetryTaskExtension>("retry") {
            if (System.getenv("CI") == "true") {
                maxRetries.set(2)
                maxFailures.set(10)   // more than this in one task is a real break, not flakiness: don't retry
            }
        }
    }

    tasks.register("verifyTests") {
        group = "verification"
        description = "This module's unit tests (JVM, Android host, KMP jvm), as verify.sh runs them."
        dependsOn(tasks.matching { it.name in setOf("test", "testAndroidHostTest", "jvmTest") })
    }
}
