plugins { id("com.android.application") }

android {
    namespace = "com.duokai.webview"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.duokai.webview"
        minSdk = 29
        targetSdk = 36
        versionCode = 4
        versionName = "0.7.1"
    }
    signingConfigs {
        create("own") {
            storeFile = file("../app/app.keystore")
            storePassword = "duokai123"
            keyAlias = "duokai"
            keyPassword = "duokai123"
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("own")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { checkReleaseBuilds = false }
}

dependencies { implementation("androidx.webkit:webkit:1.14.0") }
