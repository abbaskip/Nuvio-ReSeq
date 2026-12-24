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
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.10.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        if (providers.environmentVariable("GITHUB_ACTIONS").orNull == "true") {
            // Gradle fetches this large test JAR before Robolectric's SDK mirror setting applies.
            maven("https://maven-central.storage-download.googleapis.com/maven2") {
                content { includeModule("org.robolectric", "nativeruntime-dist-compat") }
            }
        }
        mavenCentral()
        maven("https://jitpack.io")
        exclusiveContent {
            forRepository {
                ivy {
                    url = uri("https://github.com/Riteshp2001/mpvlibAndroid/releases/download")
                    patternLayout { artifact("v[revision]/[artifact]-[revision].[ext]") }
                    metadataSources { artifact() }
                }
            }
            filter { includeModule("app.gyrolet.mpvlib", "mpvlib-fongmi") }
        }
    }
}

rootProject.name = "My Application"
include(":app")
include(":baselineprofile")
include(":ffmpeg-decoder-downmix")
