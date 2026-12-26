pluginManagement {
    includeBuild("build-logic")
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
rootProject.name = "InstaLoader"
include(":app")
include(":core:model")
include(":core:common")
include(":core:designsystem")
include(":core:data")
include(":core:storage")
include(":core:python")
include(":engine:api")
include(":engine:instaloader")
include(":engine:gallerydl")
include(":engine:ytdlp")
include(":feature:home")
include(":feature:downloads")
include(":feature:settings")
include(":feature:login")
include(":download-service")
