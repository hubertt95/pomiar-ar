plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "pl.pacek.pomiarar"
    compileSdk = 34

    defaultConfig {
        applicationId = "pl.pacek.pomiarar"
        minSdk = 24
        targetSdk = 34
        versionCode = (project.findProperty("versionCode") as String?)?.toInt() ?: 1
        versionName = (project.findProperty("versionName") as String?) ?: "0.1"
    }
    signingConfigs {
        create("sideload") {
            storeFile = rootProject.file("keystore/pacek.jks")
            storePassword = "pacek2026"
            keyAlias = "pacek"
            keyPassword = "pacek2026"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("sideload")
        }
        debug { signingConfig = signingConfigs.getByName("sideload") }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { viewBinding = true; buildConfig = true }
    packaging { resources.excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*") }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("io.github.sceneview:arsceneview:2.2.1")
    implementation("androidx.webkit:webkit:1.11.0")
    implementation("com.google.ar:core:1.45.0")
    testImplementation("junit:junit:4.13.2")
}
