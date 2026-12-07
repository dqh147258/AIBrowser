plugins { id("com.android.application") version "9.4.1" }
android {
    namespace = "app.aibrowser.localgecko"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "app.aibrowser.localgecko"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "1"
        ndk { abiFilters += setOf("arm64-v8a", "x86_64") }
    }
    ndkVersion = "27.2.12479018"
    externalNativeBuild {
        cmake {
            path = file("../../app/src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    sourceSets["main"].java.srcDir("../../app/src/main/java/app/aibrowser/fence")
    buildFeatures { buildConfig = true }
    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            buildConfigField("boolean", "FAULT_FIXTURES", "false")
        }
        create("qa") {
            initWith(getByName("release"))
            applicationIdSuffix = ".qa"
            matchingFallbacks += "release"
            buildConfigField("boolean", "FAULT_FIXTURES", "true")
        }
    }
}
dependencies { implementation("org.mozilla.geckoview:geckoview:161.0.20261130185826") }
