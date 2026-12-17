plugins {
    kotlin("multiplatform")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    jvmToolchain(21)

    jvm()
    linuxX64 {
        binaries {
            staticLib {
                baseName = "wingmate_core"
            }
        }
    }

    sourceSets {
        val commonMain by getting {
            dependencies {
                implementation(project(":shared"))
                implementation(project(":core:domain"))
                implementation(project(":core:data"))
                implementation(project(":core:presentation"))
                implementation(project(":feature:communication:domain"))
                implementation(project(":feature:communication:data"))
                implementation(project(":feature:communication:presentation"))
                implementation(libs.koin.core)
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.ktor.client.core)
                implementation(libs.ktor.client.contentNegotiation)
                implementation(libs.ktor.serialization.json)
                implementation(libs.okio)
                implementation(libs.mvikotlin.core)
                implementation(libs.mvikotlin.main)
            }
        }

        val commonTest by getting {
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.kotlinx.coroutines.test)
                implementation(libs.ktor.client.mock)
            }
        }

        val jvmMain by getting {
            dependencies {
                implementation(libs.ktor.client.okhttp)
            }
        }

        val linuxX64Main by getting {
            dependencies {
                implementation(libs.ktor.client.curl)
            }
        }
    }
}

// Keep runtime dependencies separate (including service descriptors and same-named project jars).
tasks.register("desktopJvmClasspath") {
    val runtime = files(tasks.named("jvmJar"), configurations.named("jvmRuntimeClasspath"))
    val output = layout.buildDirectory.file("desktop/classpath.txt")
    inputs.files(runtime)
    outputs.file(output)
    doLast { output.get().asFile.writeText(runtime.asPath) }
}
