plugins {
    alias(libs.plugins.kmp)
    alias(libs.plugins.library)
    alias(libs.plugins.serialization)
}

android {
    namespace = "house.movies.core"
    compileSdk = 35
    defaultConfig.minSdk = 26
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    androidTarget()
    jvm()
    sourceSets {
        commonMain.dependencies {
            api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
        }
        commonTest.dependencies { implementation(kotlin("test")) }
        listOf(androidMain, jvmMain).forEach {
            it.get().kotlin.srcDir("src/jvmAndAndroid/kotlin")
            it.get().dependencies {
                api("com.squareup.okhttp3:okhttp:4.12.0")
                api("org.jsoup:jsoup:1.18.3")
            }
        }
    }
}
