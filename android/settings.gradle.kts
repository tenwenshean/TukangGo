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

rootProject.name = "TukangGo"

include(":core")      // shared code: Supabase, models, maps, chat, reports, notifications
include(":customer")  // TukangGo app for customers
include(":worker")    // TukangGo Worker app
