plugins {
    alias(libs.plugins.androidLibrary)
}

// Binder interface between Wingmate and the Wingmate Call extension (#436).
// Both apps depend on this module so the protocol lives in one place.
android {
    namespace = "io.github.jdreioe.wingmate.call.protocol"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
    }

    buildFeatures {
        aidl = true
    }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
}
