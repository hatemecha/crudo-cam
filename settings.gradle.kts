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

rootProject.name = "CrudoCam"

include(
    ":app",
    ":core-model",
    ":camera",
    ":pipeline",
    ":storage",
    ":tools:device-probe",
)

