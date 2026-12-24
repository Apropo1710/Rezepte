import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Jeder Build bei GitHub bekommt eine fortlaufende Nummer; lokal ist sie 0.
val runNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0
val buildTime: String = ZonedDateTime.now(ZoneId.of("Europe/Berlin")).format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))
// Die Hauptversion (REZEPTE_RELEASE=1, nur im Release-Workflow) zählt 1.0.N, die Testversion 0.1.N.
val isRelease = System.getenv("REZEPTE_RELEASE") == "1"

android {
    namespace = "de.rezepte.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "de.rezepte.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1 + runNumber
        // Nur 64-Bit-ARM (alle aktuellen Redmi- und Samsung-Handys) und nur Deutsch/Englisch: spart rund die Hälfte der Größe.
        ndk { abiFilters += listOf("arm64-v8a") }
        resourceConfigurations += listOf("de", "en")
        versionName = if (isRelease) "1.0.$runNumber" else "0.1.$runNumber"
        buildConfigField("String", "BUILD_TIME", "\"$buildTime\"")
    }

    signingConfigs {
        // Fester Testschlüssel, absichtlich im Git: gilt nur für die Testversion (.debug), damit sich neue Testversionen
        // über die alte installieren lassen. Die Hauptversion wird nie damit signiert.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        // Der private Schlüssel liegt nie im Git: CI liest ihn aus den REZEPTE_*-Secrets nach RUNNER_TEMP.
        create("release") {
            storeFile = file(System.getenv("REZEPTE_KEYSTORE_PATH") ?: "release.keystore")
            storePassword = System.getenv("REZEPTE_STORE_PASSWORD")
            keyAlias = System.getenv("REZEPTE_KEY_ALIAS")
            keyPassword = System.getenv("REZEPTE_KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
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
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
