plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ktfmt)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.room)
    alias(libs.plugins.wire)
}

// Prototype of issue #90: -PpdfLibs=none, openpdf, pdfbox or all (default), to weigh each library.
val pdfLibs = providers.gradleProperty("pdfLibs").getOrElse("all")
val withOpenPdf = pdfLibs == "openpdf" || pdfLibs == "all"
val withPdfBox = pdfLibs == "pdfbox" || pdfLibs == "all"

android {
    namespace = "com.anvret.androidnotes"
    // Compose 1.13 needs the 37.1 APIs.
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        // Not the application ID of the app: the prototype never touches the real notes.
        applicationId = "com.anvret.androidnotes.pdfproto"
        minSdk = 34
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    // PdfBox-Android writes to the log of Android.
    testOptions { unitTests.isReturnDefaultValues = true }

    buildTypes {
        // To measure on the tablet: a debug build is about twice as slow.
        release { signingConfig = signingConfigs.getByName("debug") }
        // Only to weigh the libraries.
        create("minified") {
            initWith(getByName("release"))
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "minified-rules.pro",
            )
        }
    }

    if (withOpenPdf) sourceSets["main"].java.directories.add("src/openpdf/java")
    sourceSets["main"]
        .kotlin
        .directories
        .addAll(
            listOf(
                if (withOpenPdf) "src/openpdf/java" else "src/openpdfNone/java",
                if (withPdfBox) "src/pdfbox/java" else "src/pdfboxNone/java",
            ),
        )
}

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

    if (withOpenPdf) implementation(libs.openpdf)
    if (withPdfBox) {
        implementation(libs.pdfbox.android) {
            // Bouncy Castle is only for PDFs encrypted with certificates, which are refused.
            // -PbouncyCastle keeps it, to weigh it.
            if (!providers.gradleProperty("bouncyCastle").isPresent) {
                exclude(group = "org.bouncycastle")
            }
        }
    }

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
}
