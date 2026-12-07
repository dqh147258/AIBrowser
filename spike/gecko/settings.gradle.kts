pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        exclusiveContent {
            forRepository { maven("https://maven.mozilla.org/maven2") }
            filter { includeGroup("org.mozilla.geckoview") }
        }
    }
}
rootProject.name = "LocalGeckoProbe"
