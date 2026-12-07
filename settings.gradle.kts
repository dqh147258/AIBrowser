import org.gradle.api.initialization.resolve.RepositoriesMode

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
        exclusiveContent {
            forRepository {
                maven("https://maven.mozilla.org/maven2") { name = "Mozilla" }
            }
            filter { includeGroup("org.mozilla.geckoview") }
        }
        exclusiveContent {
            forRepository {
                ivy {
                    name = "AndroidLibXrayLite"
                    url = uri("https://github.com/2dust/AndroidLibXrayLite/releases/download/")
                    patternLayout { artifact("[revision]/[artifact].[ext]") }
                    metadataSources { artifact() }
                }
            }
            filter { includeModule("com.github.2dust", "libv2ray") }
        }
    }
}

rootProject.name = "AIBrowser"
include(":app")
