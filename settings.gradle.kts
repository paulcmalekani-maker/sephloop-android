pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Required by LiveKit's Android SDK and optional Compose components.
        maven { url = uri("https://jitpack.io") }
    }
}
rootProject.name = "SephLoop"
include(":app")
