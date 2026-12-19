import java.time.Duration

import java.util.Base64

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    lint {
        error += "NewApi"
        abortOnError = true
    }
    namespace = "uk.wardy.shiftwake"
    compileSdk = 35

    defaultConfig {
        applicationId = "uk.wardy.shiftwake"
        minSdk = 26
        targetSdk = 35
        versionName = "1.0.0"
        // 1.2.3 -> 10203, so the code always rises with the version. CI checks the tag against versionName.
        versionCode = versionName!!.split('.').map { it.toInt() }.let { (major, minor, patch) ->
            require(minor < 100 && patch < 100) { "versionName minor and patch must be below 100" }
            major * 10000 + minor * 100 + patch
        }
    }

    // Release signing comes from the environment (CI secrets). CI fails tag builds without it.
    // For local/non-tag builds the release APK falls back to debug signing with a warning.
    val signingKeystoreB64: String? = System.getenv("SIGNING_KEYSTORE_B64")?.takeIf { it.isNotBlank() }
    val releaseSigning = signingKeystoreB64?.let { b64 ->
        val keystore = layout.buildDirectory.file("signing/release.jks").get().asFile
        keystore.parentFile.mkdirs()
        keystore.writeBytes(Base64.getMimeDecoder().decode(b64))
        signingConfigs.create("release") {
            storeFile = keystore
            storePassword = System.getenv("SIGNING_STORE_PASSWORD")
            keyAlias = System.getenv("SIGNING_KEY_ALIAS")
            keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = releaseSigning ?: run {
                logger.warn("Release build is DEBUG-signed: signing secrets not set")
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.timeout.set(Duration.ofMinutes(15))
                it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.window.size)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    // Bundled on-device model (no Play services download, no network).
    implementation(libs.mlkit.text.recognition)
    implementation(libs.pdfbox.android)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)

    testImplementation(libs.junit4)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(platform(libs.androidx.compose.bom))
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}
