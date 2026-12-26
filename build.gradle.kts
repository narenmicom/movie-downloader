plugins {
    alias(libs.plugins.android) apply false
    alias(libs.plugins.library) apply false
    alias(libs.plugins.kmp) apply false
    alias(libs.plugins.jvm) apply false
    alias(libs.plugins.mobile) apply false
    alias(libs.plugins.serialization) apply false
    alias(libs.plugins.compiler) apply false
    alias(libs.plugins.desktop) apply false
}

val ktfmt by configurations.creating { isTransitive = false }

dependencies { ktfmt("com.facebook:ktfmt:0.54:jar-with-dependencies") }

val kotlinSources =
    fileTree(rootDir) { include("*.gradle.kts", "*/build.gradle.kts", "*/src/**/*.kt") }

for (taskName in listOf("checkKotlinFormat", "formatKotlin")) {
    tasks.register<JavaExec>(taskName) {
        group = if (taskName == "checkKotlinFormat") "verification" else "formatting"
        classpath = ktfmt
        mainClass.set("com.facebook.ktfmt.cli.Main")
        args("--kotlinlang-style")
        if (taskName == "checkKotlinFormat") args("--dry-run", "--set-exit-if-changed")
        args(kotlinSources.files.sorted().map { it.absolutePath })
    }
}
