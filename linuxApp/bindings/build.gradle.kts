plugins {
    kotlin("multiplatform")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    jvmToolchain(21)

    jvm()
    linuxX64 {
        compilations.getByName("main").cinterops.create("cloud")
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

// Only public installed-app configuration enters the native binary.
val desktopOAuth by tasks.registering {
    val keys = listOf("GOOGLE_DESKTOP_CLIENT_ID", "GOOGLE_DESKTOP_CLIENT_SECRET", "MICROSOFT_CLIENT_ID")
    val values = keys.associateWith { providers.gradleProperty("WINGMATE_$it").orElse("") }
    inputs.properties(values)
    val output = layout.buildDirectory.dir("generated/desktopOAuth")
    outputs.dir(output)
    doLast {
        output.get().file("DesktopOAuth.kt").asFile.writeText(
            "package io.github.jdreioe.wingmate.linux\n" + values.entries.joinToString("\n") { (key, prop) ->
                val value = prop.get().trim()
                require(value.matches(Regex("[a-zA-Z0-9._-]*"))) { "Invalid public OAuth configuration" }
                "internal const val $key = \"$value\""
            },
        )
    }
}
kotlin.sourceSets.getByName("linuxX64Main").kotlin.srcDir(desktopOAuth)

// Keep runtime dependencies separate (including service descriptors and same-named project jars).
tasks.register("desktopJvmClasspath") {
    val runtime = files(tasks.named("jvmJar"), configurations.named("jvmRuntimeClasspath"))
    val output = layout.buildDirectory.file("desktop/classpath.txt")
    inputs.files(runtime)
    outputs.file(output)
    doLast { output.get().asFile.writeText(runtime.asPath) }
}

// Relocatable copy for installers: jars get order-prefixed names because project jars share names
// (domain-jvm.jar, data-jvm.jar). classpath.txt lists them one per line, relative to its folder.
tasks.register("desktopJvmBundle") {
    val runtime = files(tasks.named("jvmJar"), configurations.named("jvmRuntimeClasspath"))
    val output = layout.buildDirectory.dir("desktop/bundle/core")
    inputs.files(runtime)
    outputs.dir(output)
    doLast {
        val dir = output.get().asFile
        dir.deleteRecursively()
        dir.mkdirs()
        val names = runtime.files.mapIndexed { index, jar ->
            "%03d-%s".format(index, jar.name).also { jar.copyTo(dir.resolve(it)) }
        }
        dir.resolve("classpath.txt").writeText(names.joinToString("\n", postfix = "\n"))
    }
}
