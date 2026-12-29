pluginManagement {
  repositories {
    google {
      content {
        includeGroupByRegex("com\\.android.*")
        includeGroupByRegex("com\\.google.*")
        includeGroupByRegex("androidx.*")
      }
    }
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

rootProject.name = "Steuer-Assistent Anlage V"

include(":app")
// Lokale KI: leicht entfernbar, siehe lokaleki/README.md. Zum Ausprobieren ohne sie: -Pimmopilot.lokaleKi=false
if (file("lokaleki/build.gradle.kts").exists() && providers.gradleProperty("immopilot.lokaleKi").orNull != "false") include(":lokaleki")
