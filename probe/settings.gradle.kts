// Probe terpisah: sengaja bukan bagian dari settings.gradle.kts root, supaya
// `./gradlew assembleRelease` di CI tetap hanya membangun modul LSPosed.
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "raw-probe"
