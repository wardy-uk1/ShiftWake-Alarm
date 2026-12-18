plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "uk.wardy.shiftwake"
    compileSdk = 35

    defaultConfig {
        applicationId = "uk.wardy.shiftwake"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
                System.getProperty("https.proxyHost")?.let { h -> it.systemProperty("robolectric.dependency.proxy.host", h) }
                System.getProperty("https.proxyPort")?.let { p -> it.systemProperty("robolectric.dependency.proxy.port", p) }
            }
        }
    }

    buildFeatures {
        compose = true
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
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// Robolectric's native graphics runtime jar redirects to a host unreachable in this build
// environment; the data-layer tests do not use native graphics, so exclude it.
configurations.configureEach {
    if (name.contains("UnitTest", ignoreCase = true)) {
        exclude(group = "org.robolectric", module = "nativeruntime-dist-compat")
    }
}
