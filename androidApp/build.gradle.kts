import java.util.Base64
import java.util.Properties
import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.TaskAction

abstract class IncrementVersionCodeTask : DefaultTask() {
    @get:Internal
    abstract val versionFile: RegularFileProperty

    @TaskAction
    fun increment() {
        val file = versionFile.get().asFile
        val properties = Properties()
        if (file.exists()) {
            file.inputStream().use(properties::load)
        }
        val nextCode = (properties.getProperty("versionCode")?.toIntOrNull() ?: 1) + 1
        properties.setProperty("versionCode", nextCode.toString())
        file.outputStream().use { properties.store(it, "Auto-incremented by build") }
        logger.lifecycle("Version code incremented to $nextCode")
    }
}

fun toBuildConfigStringLiteral(value: String): String {
    val escaped = value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
    return "\"$escaped\""
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.github.triplet.play")
}

// CI/CD: decode upload keystore and Play Console service account
// from env vars (injected by `infisical run` in CI pipelines).
val ciKeystoreBase64 = System.getenv("WINGMATE_KEYSTORE_BASE64")
if (!ciKeystoreBase64.isNullOrBlank()) {
    val f = file("$buildDir/tmp/keystore/release.keystore")
    f.parentFile.mkdirs()
    f.writeBytes(Base64.getDecoder().decode(ciKeystoreBase64))
}

val ciServiceAccountBase64 = System.getenv("WINGMATE_PLAY_SERVICE_ACCOUNT_JSON")
if (!ciServiceAccountBase64.isNullOrBlank()) {
    val f = file("$buildDir/tmp/play/service-account.json")
    f.parentFile.mkdirs()
    f.writeText(String(Base64.getDecoder().decode(ciServiceAccountBase64), Charsets.UTF_8))
}

android {
    sourceSets.getByName("main").assets.srcDir(rootProject.file("notices"))
    namespace = "com.hojmoseit.wingmate"
    // Compose 1.13 (BOM 2026.11.01) requires compileSdk 37.1. Keep targetSdk
    // on the catalog major so this bump does not opt the app into new runtime behavior.
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) {
            minorApiLevel = 1
        }
    }

    val versionPropsFile = project.file("../version.properties")
    val versionProps = Properties()
    if (versionPropsFile.exists()) {
        versionPropsFile.inputStream().use { versionProps.load(it) }
    }
    val vCode = System.getenv("WINGMATE_VERSION_CODE")?.toIntOrNull()
        ?: (versionProps.getProperty("versionCode") ?: "1").toInt()
    val vName = System.getenv("WINGMATE_VERSION_NAME")
        ?: (versionProps.getProperty("versionName") ?: "1.0")

    fun resolveConfigValue(key: String): String {
        val localProperties = Properties()
        val localPropertiesFile = rootProject.file("local.properties")
        if (localPropertiesFile.exists()) {
            localPropertiesFile.inputStream().use(localProperties::load)
        }
        return sequenceOf(
            System.getenv("WINGMATE_$key"),
            localProperties.getProperty("WINGMATE_$key"),
            localProperties.getProperty(key),
            providers.gradleProperty("WINGMATE_$key").orNull,
        ).firstOrNull { !it.isNullOrBlank() } ?: ""
    }

    val aptabaseAppKey = resolveConfigValue("APTABASE_APP_KEY")
    val openSymbolsProxyUrl = resolveConfigValue("OPENSYMBOLS_PROXY_URL")
        .ifBlank { "https://wingmate-opensymbols-proxy.patient-mouse-467e.workers.dev" }
    // Remote Screens cloud drives. Both are public client configuration, not secrets.
    // OneDrive: the Microsoft Entra app (client) ID whose redirect is wingmate-auth://oauth.
    val microsoftClientId = resolveConfigValue("MICROSOFT_CLIENT_ID")
    // Google Drive: true once an Android OAuth client (package + signing SHA-1) exists in Google Cloud.
    val googleDriveAndroidEnabled = resolveConfigValue("GOOGLE_DRIVE_ANDROID_ENABLED").toBoolean()

    defaultConfig {
        applicationId = "com.hojmoseit.wingmate"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = vCode
        versionName = vName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField(
            "String",
            "OPENSYMBOLS_PROXY_URL",
            toBuildConfigStringLiteral(openSymbolsProxyUrl)
        )
        buildConfigField(
            "String",
            "APTABASE_APP_KEY",
            toBuildConfigStringLiteral(aptabaseAppKey)
        )
        buildConfigField(
            "String",
            "MICROSOFT_CLIENT_ID",
            toBuildConfigStringLiteral(microsoftClientId)
        )
        buildConfigField(
            "boolean",
            "GOOGLE_DRIVE_ANDROID_ENABLED",
            googleDriveAndroidEnabled.toString()
        )
    }

    tasks.register<IncrementVersionCodeTask>("incrementVersionCode") {
        versionFile.set(layout.projectDirectory.file("../version.properties"))
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        disable += "Instantiatable"
    }

    androidResources {
        // Libraries bundle languages Google Play refuses to translate, such as Kannada and Catalan.
        localeFilters += listOf("en", "da", "da-rDK")
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    signingConfigs {
        create("release") {
            val ciFile = file("$buildDir/tmp/keystore/release.keystore")
            storeFile = if (ciFile.exists()) ciFile
                else file("release.keystore").takeIf { it.exists() }
            storePassword = providers.environmentVariable("WINGMATE_KEYSTORE_PASSWORD").orElse("").get()
            keyAlias = providers.environmentVariable("WINGMATE_KEY_ALIAS").orElse("").get()
            keyPassword = providers.environmentVariable("WINGMATE_KEY_PASSWORD").orElse("").get()
        }
    }

    buildTypes {
        getByName("debug") {
            // Install development builds alongside the signed release app.
            applicationIdSuffix = ".dev"
        }
        getByName("release") {
            signingConfig = signingConfigs.getByName("release")
            // Keep a mapping file for Google Play so R8-obfuscated crash reports
            // can be translated back to the original Kotlin/Java symbols.
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )

            // Package unstripped native symbols from dependency-provided .so files
            // for upload to Google Play Console alongside the App Bundle.
            ndk {
                debugSymbolLevel = "FULL"
            }
        }
    }
}

// Persist the next version code after an app bundle task completes. The bundle
// uses the code read during configuration; the next bundle picks up the
// incremented value from version.properties.
androidComponents.onVariants(androidComponents.selector().all()) { variant ->
    val bundleTaskName = "bundle${variant.name.replaceFirstChar { it.uppercase() }}"
    tasks.matching { it.name == bundleTaskName }.configureEach {
        finalizedBy("incrementVersionCode")
    }
}

play {
    val ciFile = file("$buildDir/tmp/play/service-account.json")
    serviceAccountCredentials.set(
        if (ciFile.exists()) ciFile
        else file("service-account.json")
    )
    track.set("alpha")
}

dependencies {
    implementation(project(":shared"))
    // Explicit until remaining Android UI helpers (BoardImportService, ImageCacher,
    // ArasaacSymbolDownloadService, OpenSymbolsClient, SystemVoiceProvider) move behind facades.
    implementation(project(":core:data"))

    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    androidTestImplementation(composeBom)
    androidTestImplementation(libs.androidx.testExt.junit)
    // Compose UI Test still brings Espresso 3.5 transitively. That release
    // reflects on InputManager.getInstance(), which no longer exists on API 36.
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")

    // Common AndroidX helpers
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.lifecycle.runtimeKtx)
    implementation(libs.androidx.lifecycle.runtimeCompose)
    implementation(libs.androidx.lifecycle.viewmodelCompose)

    implementation(libs.androidx.activity.compose)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    // Binder interface to the Wingmate Call extension (#438).
    implementation(project(":callProtocol"))

    // Image loading
    implementation(libs.coil.compose)
    implementation(libs.coil.svg)
    implementation(libs.coil.network.okhttp)

    // DI
    implementation(libs.koin.core)
    implementation(libs.koin.compose)

    implementation(libs.kotlinx.serialization.json)

    // Dual-screen / WindowManager (API 34+ rear display & window area APIs)
    implementation(libs.androidx.window)

    // Unit testing
    testImplementation(project(":feature:communication:data"))
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
}

kotlin {
    jvmToolchain(21)
}
