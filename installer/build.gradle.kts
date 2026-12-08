// ShontiNuvio installer: a small TV app that downloads ShontiNuvio and installs it through Android's PackageInstaller
// session API, the way an app store does. An APK opened from a file (Downloader, a browser) is marked as installed
// "from a file" on Android 13+, and Android then refuses to turn on its accessibility service (the launcher's Home
// button). Installed through this app it is not marked, so the switch turns on normally.
// Plain Java and framework classes only: no Kotlin, no libraries, so it stays tiny and builds on its own.
plugins {
    alias(libs.plugins.android.application)
}

val shontiStoreFile: String? = System.getenv("NUVIO_RELEASE_STORE_FILE")

android {
    namespace = "com.shontinuvio.installer"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.shontinuvio.installer"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    signingConfigs {
        if (shontiStoreFile != null) {
            create("shonti") {
                storeFile = file(shontiStoreFile)
                keyAlias = System.getenv("NUVIO_RELEASE_KEY_ALIAS")
                keyPassword = System.getenv("NUVIO_RELEASE_KEY_PASSWORD")
                storePassword = System.getenv("NUVIO_RELEASE_STORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (shontiStoreFile != null) signingConfigs.getByName("shonti") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}
