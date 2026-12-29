plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ktlint)
}

android {
    namespace = "io.github.stephanullmann.wradar"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.stephanullmann.wradar"
        minSdk = 37
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }

    buildFeatures {
        compose = true
    }

    buildTypes {
        release {
            // Debug-Schlüssel, damit installRelease ohne Geheimnisse läuft. Für eine Weitergabe ist ein eigener nötig.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.maplibre)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

// osv-scanner liest die aufgelösten Versionen aus app/gradle.lockfile. STRICT lässt den Build scheitern,
// wenn die Datei fehlt oder nicht mehr zu den Abhängigkeiten passt, der Scan prüft also nie einen alten Stand.
// Gesperrt ist, was in der App landet oder in den Tests läuft, nicht das Innenleben von Android Lint und ktlint.
dependencyLocking {
    lockMode = LockMode.STRICT
}
configurations.configureEach {
    if (name == "releaseRuntimeClasspath" || name == "debugUnitTestRuntimeClasspath") {
        resolutionStrategy.activateDependencyLocking()
    }
}

val vulnerabilityScan =
    tasks.register<Exec>("vulnerabilityScan") {
        group = "verification"
        description = "Sucht in den Abhängigkeiten nach bekannten Schwachstellen (OSV-Datenbank)."
        commandLine("osv-scanner", "scan", "source", "--lockfile=gradle.lockfile")
    }

tasks.check {
    dependsOn("assembleRelease", vulnerabilityScan)
}
