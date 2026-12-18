plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.typefocus.app"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.typefocus.app.blackbox"
        minSdk = 30
        targetSdk = 37
        versionCode = 15
        versionName = "0.7.4-alpha"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
