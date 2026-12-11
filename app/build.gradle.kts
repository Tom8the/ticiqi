plugins {
    id("com.android.application")
}

android {
    namespace = "com.ticiqi.prompter"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.ticiqi.prompter"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
