import java.util.Base64

plugins {
    alias(libs.plugins.androidApplication)
}

// Release signing key from Infisical (prod), injected by CI or `infisical run`. Without it,
// release builds are unsigned. See .github/workflows/release-call.yml.
val releaseKeystore: File? = System.getenv("WINGMATE_CALL_KEYSTORE_BASE64")
    ?.takeIf { it.isNotBlank() }
    ?.let { encoded ->
        layout.buildDirectory.file("tmp/keystore/call-release.p12").get().asFile.apply {
            parentFile.mkdirs()
            writeBytes(Base64.getDecoder().decode(encoded))
        }
    }

// Wingmate Call: lets Wingmate speak into cellular calls via Shizuku (#436, #437).
// Distributed through GitHub Releases, not Google Play.
android {
    namespace = "io.github.jdreioe.wingmate.call"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.hojmoseit.wingmate.call"
        // AudioTrack.Builder.setContext (shell attribution for call audio) is Android 14+.
        minSdk = 34
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        // CI derives both from the call-vX.Y.Z tag.
        versionCode = System.getenv("WINGMATE_CALL_VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = System.getenv("WINGMATE_CALL_VERSION_NAME") ?: "0.1.0"
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = releaseKeystore
                storeType = "PKCS12"
                storePassword = System.getenv("WINGMATE_CALL_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("WINGMATE_CALL_KEY_ALIAS")
                keyPassword = System.getenv("WINGMATE_CALL_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".dev"
        }
        getByName("release") {
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        aidl = true
        buildConfig = true
    }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":callProtocol"))
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
}
