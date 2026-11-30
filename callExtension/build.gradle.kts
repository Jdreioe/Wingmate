plugins {
    alias(libs.plugins.androidApplication)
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
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".dev"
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
