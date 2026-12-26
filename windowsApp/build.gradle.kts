import java.util.Properties
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.jvm)
    alias(libs.plugins.desktop)
    alias(libs.plugins.compiler)
    alias(libs.plugins.serialization)
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("io.ktor:ktor-server-websockets:${libs.versions.ktor.get()}")
    implementation("io.ktor:ktor-server-netty:${libs.versions.ktor.get()}")
    implementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
    implementation("org.jmdns:jmdns:3.6.1")
    implementation("org.xerial:sqlite-jdbc:3.49.1.0")
    implementation("net.java.dev.jna:jna-platform:5.17.0")
    testImplementation(kotlin("test"))
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}

val releases =
    Properties().apply {
        rootProject
            .file("shared/src/commonMain/resources/family-releases.properties")
            .inputStream()
            .use { load(it) }
    }

compose.desktop.application {
    mainClass = "house.movies.MainKt"
    nativeDistributions {
        targetFormats(TargetFormat.Msi)
        packageName = "Family Movies"
        packageVersion = releases.getProperty("windowsVersion")
        modules("java.sql", "jdk.crypto.ec", "java.naming", "jdk.unsupported", "java.management")
        windows {
            upgradeUuid = "3516f9b8-e9a5-482e-a213-6aeb9b04f8de"
            menu = true
        }
    }
}

// A Windows build can also be assembled on non-Windows CI hosts without invoking jpackage.
val windowsRuntime by
    configurations.creating {
        isCanBeConsumed = false
        extendsFrom(configurations.implementation.get(), configurations.runtimeOnly.get())
        attributes {
            attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
            attribute(
                org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType.attribute,
                org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType.jvm,
            )
        }
        resolutionStrategy.dependencySubstitution {
            substitute(module("org.jetbrains.compose.desktop:desktop-jvm-macos-arm64"))
                .using(
                    module(
                        "org.jetbrains.compose.desktop:desktop-jvm-windows-x64:${libs.versions.compose.get()}"
                    )
                )
            substitute(module("org.jetbrains.compose.desktop:desktop-jvm-macos-x64"))
                .using(
                    module(
                        "org.jetbrains.compose.desktop:desktop-jvm-windows-x64:${libs.versions.compose.get()}"
                    )
                )
            substitute(module("org.jetbrains.compose.desktop:desktop-jvm-linux-x64"))
                .using(
                    module(
                        "org.jetbrains.compose.desktop:desktop-jvm-windows-x64:${libs.versions.compose.get()}"
                    )
                )
        }
    }

tasks.register<Zip>("windowsZip") {
    archiveFileName.set("FamilyMovies-windows-x64.zip")
    into("FamilyMovies/lib") {
        from(tasks.jar)
        from(windowsRuntime)
    }
    into("FamilyMovies") { from("src/launcher") }
}
