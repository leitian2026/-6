plugins { id("com.android.application") }

android {
    namespace = "com.duokai.browser"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        applicationId = "com.duokai.browser"
        minSdk = 29
        targetSdk = 36
        versionCode = 3
        versionName = "0.2.0"
    }
    signingConfigs {
        create("own") {
            storeFile = file("app.keystore")
            storePassword = "duokai123"
            keyAlias = "duokai"
            keyPassword = "duokai123"
        }
    }
    buildTypes { release { signingConfig = signingConfigs.getByName("own") } }
    packaging { jniLibs { useLegacyPackaging = true } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { checkReleaseBuilds = false }
}

dependencies { implementation("org.mozilla.geckoview:geckoview-arm64-v8a:162.0.20261214154921") }
