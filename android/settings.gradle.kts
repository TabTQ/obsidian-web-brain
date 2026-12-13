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

rootProject.name = "brain-android"

include(
    ":app",
    ":core:model",
    ":core:network",
    ":core:security",
    ":core:data",
    ":core:designsystem",
    ":feature:connect",
    ":feature:home",
    ":feature:search",
    ":feature:note",
    ":feature:capture",
    ":feature:settings",
    ":widgets",
)
