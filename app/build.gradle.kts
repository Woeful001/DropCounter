plugins {
    id("com.android.application")
}

android {
    namespace = "com.yg.dropcounter"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.yg.dropcounter"
        minSdk = 24
        targetSdk = 34
        versionCode = 6
        versionName = "1.5"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // 自己侧载用，直接拿 debug 证书签
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}
