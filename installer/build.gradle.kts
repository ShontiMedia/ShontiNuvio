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
        versionCode = 3
        versionName = "1.2"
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

    buildFeatures {
        buildConfig = true
    }

    // Two installers from one source (owner 2026-12-08): "store" installs the public build, "beta" (its own app,
    // "מתקין שונטי בדיקה", next to the other) installs the latest unchecked build from the rolling test release.
    flavorDimensions += "channel"
    productFlavors {
        create("store") {
            dimension = "channel"
            buildConfigField(
                "String[]", "APK_URLS",
                "{\"https://github.com/ShontiMedia/ShontiNuvio/releases/download/stable/ShontiNuvio-stable.apk\", " +
                    "\"https://github.com/ShontiMedia/ShontiNuvio/releases/download/dev/ShontiNuvio-dev.apk\"}"
            )
            // The file made for this TV's processor (2026-12-21): about half the size of the universal file above.
            // "%s" becomes arm64 or arm32. Missing (older releases) -> the universal file.
            buildConfigField(
                "String", "ABI_APK_URL",
                "\"https://github.com/ShontiMedia/ShontiNuvio/releases/download/stable/ShontiNuvio-stable-%s.apk\""
            )
            // Phones and tablets get the phone app (2026-12-21): the newest RELEASED phone build, read from the phone
            // update feed (only shonti-mobile-promote.yml writes it, so never an unchecked build).
            buildConfigField(
                "String", "PHONE_FEED_URL",
                "\"https://github.com/ShontiMedia/ShontiNuvio/releases/download/mobile-updates/releases.json\""
            )
            buildConfigField("String", "PHONE_APK_URL", "\"\"")
        }
        create("beta") {
            dimension = "channel"
            applicationIdSuffix = ".test"
            versionNameSuffix = "-test"
            buildConfigField(
                "String[]", "APK_URLS",
                "{\"https://github.com/ShontiMedia/ShontiNuvio/releases/download/test/ShontiNuvio-test.apk\"}"
            )
            buildConfigField(
                "String", "ABI_APK_URL",
                "\"https://github.com/ShontiMedia/ShontiNuvio/releases/download/test/ShontiNuvio-test-%s.apk\""
            )
            // Test installer on a phone/tablet: the rolling phone test build ("%s" = arm64-v8a / armeabi-v7a).
            buildConfigField("String", "PHONE_FEED_URL", "\"\"")
            buildConfigField(
                "String", "PHONE_APK_URL",
                "\"https://github.com/ShontiMedia/ShontiNuvio/releases/download/mobile/ShontiNuvio-Mobile-%s.apk\""
            )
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
