plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ktfmt)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.room)
    alias(libs.plugins.wire)
}

// The release key is kept outside the repository, see docs/signing.md. An empty value is a missing
// one.
fun signingProperty(name: String): String? =
    providers.gradleProperty("androidnotes.$name").orNull?.takeIf { it.isNotBlank() }

val releaseKeystore = signingProperty("keystore")
val releaseKeyAlias = signingProperty("keyAlias")
val releaseKeystorePassword = signingProperty("keystorePassword")

android {
    namespace = "com.anvret.androidnotes"
    // Compose 1.13 needs the 37.1 APIs.
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "com.anvret.androidnotes"
        minSdk = 34
        targetSdk = 37
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            storeFile = releaseKeystore?.let { file(it) }
            keyAlias = releaseKeyAlias
            storePassword = releaseKeystorePassword
            // A PKCS12 keystore has one password for the file and its keys.
            keyPassword = releaseKeystorePassword
        }
    }

    buildTypes { release { signingConfig = signingConfigs.getByName("release") } }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }
}

// Only the tasks that sign need the key: debug builds, tests and lint work without it.
val checkReleaseSigning by tasks.registering {
    description = "Fails with a clear message when the release key is not set up."
    val missing =
        listOfNotNull(
            "androidnotes.keystore".takeIf { releaseKeystore == null },
            "androidnotes.keyAlias".takeIf { releaseKeyAlias == null },
            "androidnotes.keystorePassword".takeIf { releaseKeystorePassword == null },
        )
    val keystoreFile = releaseKeystore?.let { file(it) }
    doLast {
        if (missing.isNotEmpty()) {
            throw GradleException(
                "No release key: ${missing.joinToString()} not set in ~/.gradle/gradle.properties. " +
                    "See docs/signing.md.",
            )
        }
        if (keystoreFile?.isFile != true) {
            throw GradleException(
                "No release key: androidnotes.keystore names a file that does not exist, " +
                    "$keystoreFile. See docs/signing.md.",
            )
        }
    }
}

tasks
    .matching { it.name in setOf("validateSigningRelease", "packageRelease", "signReleaseBundle") }
    .configureEach { dependsOn(checkReleaseSigning) }

ktfmt { kotlinLangStyle() }

room { schemaDirectory("$projectDir/schemas") }

wire { kotlin {} }

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    // Typed navigation routes.
    implementation(libs.kotlinx.serialization.core)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)

    // Draws the previews in Android Studio.
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)

    // The ink engine (ADR 0003).
    implementation(libs.androidx.ink.authoring)
    implementation(libs.androidx.ink.brush)
    implementation(libs.androidx.ink.geometry)
    implementation(libs.androidx.ink.rendering)
    implementation(libs.androidx.ink.strokes)
    implementation(libs.androidx.input.motionprediction)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
}
