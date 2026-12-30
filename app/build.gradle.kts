import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ktlint)
}

// Name, Adresse und Prüfsumme der mitgelieferten Karte, geschrieben von tools/build_map_package.py.
val mapPackage =
    Properties().apply {
        load(
            providers
                .fileContents(layout.projectDirectory.file("map-package.properties"))
                .asText
                .get()
                .reader(),
        )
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
        buildConfigField("String", "MAP_PACKAGE", "\"${mapPackage["name"]}\"")
        // Fairphone und Emulator. MapLibre bringt sonst auch 32-Bit-Fassungen mit.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    // Die Kacheln im Paket sind schon gepackt.
    androidResources { noCompress += "db" }

    buildTypes {
        release {
            // R8 entfernt ungenutzten Code und kürzt Namen. Was MapLibre aus C++ aufruft, schützt es mit eigenen Regeln.
            optimization { enable = true }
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

/**
 * Hält die mitgelieferte Karte bereit und legt sie zu den Dateien der App. Geladen wird nur, wenn [download] fehlt oder
 * nicht zur Prüfsumme passt. Die Datei liegt außerhalb von build/, deshalb überlebt sie `./gradlew clean`.
 */
abstract class MapPackageTask : DefaultTask() {
    @get:Input
    abstract val url: Property<String>

    @get:Input
    abstract val sha256: Property<String>

    @get:Internal
    abstract val offline: Property<Boolean>

    @get:OutputFile
    abstract val download: RegularFileProperty

    @get:OutputDirectory
    abstract val assets: DirectoryProperty

    @TaskAction
    fun provide() {
        val file = download.get().asFile
        if (!file.exists() || sha256Of(file) != sha256.get()) fetch(file)
        file.copyTo(assets.file("map/package.db").get().asFile, overwrite = true)
    }

    /** Erst unter dem endgültigen Namen gilt die Datei. Ein Abbruch hinterlässt also nie eine halbe. */
    private fun fetch(file: File) {
        if (offline.get()) {
            throw GradleException(
                "Die mitgelieferte Karte fehlt oder ist beschädigt, und Gradle läuft mit --offline.\n" +
                    "Ohne --offline bauen oder die Datei selbst laden und ablegen:\n${url.get()}\n-> $file",
            )
        }
        logger.lifecycle("Lade die mitgelieferte Karte von ${url.get()}")
        val partial = Files.createTempFile(file.parentFile.toPath(), "package-", ".part").toFile()
        try {
            val connection = URI(url.get()).toURL().openConnection()
            connection.connectTimeout = 30_000
            connection.readTimeout = 30_000
            connection.getInputStream().use { input -> partial.outputStream().use(input::copyTo) }
            val actual = sha256Of(partial)
            if (actual != sha256.get()) {
                throw GradleException(
                    "Die mitgelieferte Karte von ${url.get()} hat die falsche Prüfsumme.\n" +
                        "Erwartet: ${sha256.get()} (app/map-package.properties)\nGeladen:  $actual",
                )
            }
            Files.move(partial.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (e: IOException) {
            throw GradleException(
                "Die mitgelieferte Karte lässt sich nicht laden: $e\n" +
                    "Der erste Build braucht Internet. Oder die Datei selbst laden und ablegen:\n${url.get()}\n-> $file",
                e,
            )
        } finally {
            partial.delete()
        }
    }

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.forEachBlock { block, size -> digest.update(block, 0, size) }
        return digest.digest().toHexString()
    }
}

val provideMapPackage =
    tasks.register<MapPackageTask>("provideMapPackage") {
        description = "Lädt die mitgelieferte Karte, falls sie fehlt oder beschädigt ist."
        url = mapPackage.getProperty("url")
        sha256 = mapPackage.getProperty("sha256")
        offline = gradle.startParameter.isOffline
        download = layout.projectDirectory.file("map-package/package.db")
    }

androidComponents {
    onVariants { it.sources.assets?.addGeneratedSourceDirectory(provideMapPackage, MapPackageTask::assets) }
}

// osv-scanner liest die Versionen aus app/gradle.lockfile. Gradle baut genau mit diesen Versionen oder bricht ab,
// mit STRICT auch dann, wenn die Datei fehlt. Der Scan prüft also immer, was wirklich gebaut wird.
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

tasks.withType<Test>().configureEach {
    // MapPackageTest, MapStyleTest, RadarCleanupTest und WeatherPlacesTest lesen diese Dateien direkt; ohne Angabe überspringt Gradle die Tests aus dem Cache.
    inputs.files(
        layout.projectDirectory.files(
            "map-package.properties",
            "src/main/assets/map/style.json",
            "src/main/assets/map/style-dark.json",
            "src/main/assets/map/sprites/ofm.json",
            "src/main/assets/radar/germany.txt",
            "src/main/assets/weather/places.txt",
            "src/main/res/values/colors.xml",
            "src/main/res/values-night/colors.xml",
        ),
    )
}

tasks.check {
    dependsOn("assembleRelease", vulnerabilityScan)
}
