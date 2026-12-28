plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.ksp)
}

// Plan I3 Task 1: the library database (Room) on both phones, one schema and one migration chain. Android keeps
// Room's framework SQLite as before (:core:library re-exports this module); iOS uses the bundled SQLite.
kotlin {
    android {
        namespace = "app.granger.core.store"
        compileSdk { version = release(37) { minorApiLevel = 1 } }
        minSdk = 29
        // Plan I6 Task 1: the common tests (the media index on the shared fold) run on the JVM host too.
        withHostTestBuilder {}.configure { isReturnDefaultValues = true }
    }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(project(":core:zim-api"))
            api(project(":core:research"))
            api(project(":core:records"))
            // Plan I5 Task 1: the shelf reads books with the shared book rules.
            api(project(":core:books"))
            // Plan I7 Task 7a: the search by meaning (DensePassageFinder, BookVectors) is shared with the iPhone.
            api(project(":core:vectors"))
            api(libs.androidx.room.runtime)
            api(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            // Plan I7 Task 7b: the Wiktionary entry reader (DictionaryEntry) is shared with the iPhone.
            implementation(libs.ksoup)
            // Public: Bookshelf.importFrom takes a kotlinx-io Source.
            api(libs.kotlinx.io.core)
        }
        androidMain.dependencies {
            // Sidecar files through the framework SQLite, the same engine Android used before Plan I3.
            implementation(libs.androidx.sqlite.framework)
        }
        iosMain.dependencies {
            implementation(libs.androidx.sqlite.bundled)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        iosTest.dependencies { implementation(libs.kotlinx.serialization.json) }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    add("kspAndroid", libs.androidx.room.compiler)
    add("kspIosArm64", libs.androidx.room.compiler)
    add("kspIosSimulatorArm64", libs.androidx.room.compiler)
}

// The iOS tests read the exported schemas by absolute path (the Simulator sees the Mac's disk).
tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest>().configureEach {
    environment("SIMCTL_CHILD_GRANGER_REPO", rootProject.projectDir.absolutePath)
    // Real release sidecars, for a local check only (SidecarIosTest skips without them).
    environment("SIMCTL_CHILD_GRANGER_TEST_GQID", (project.findProperty("gqidTest") as String?).orEmpty())
    environment("SIMCTL_CHILD_GRANGER_TEST_GTIME", (project.findProperty("gtimeTest") as String?).orEmpty())
}

// `./gradlew testDebugUnitTest` (the app's habit) runs the host tests here too.
tasks.register("testDebugUnitTest") { dependsOn("testAndroidHostTest") }
