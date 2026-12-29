plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.visualautomation.fixture"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.example.visualautomation.fixture"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }
    flavorDimensions += "target"
    productFlavors {
        create("alpha") {
            dimension = "target"
            applicationIdSuffix = ".alpha"
            resValue("string", "fixture_name", "跨屏测试甲")
        }
        create("beta") {
            dimension = "target"
            applicationIdSuffix = ".beta"
            resValue("string", "fixture_name", "跨屏测试乙")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
