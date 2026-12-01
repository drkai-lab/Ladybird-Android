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
        // GeckoView (interim browsing engine, see Documentation/AndroidPort.md)
        maven { url = uri("https://maven.mozilla.org/maven2") }
    }
}
rootProject.name = "LadybirdAndroid"
include(":app")
