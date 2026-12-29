plugins { id("com.android.application") }
android {
    namespace = "com.example.visualautomation.fixture"
    compileSdk = 35
    defaultConfig {
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "2.0"
    }
    flavorDimensions += "side"
    productFlavors {
        for ((key, label) in mapOf("alpha" to "跨屏测试甲", "beta" to "跨屏测试乙")) {
            create(key) {
                dimension = "side"
                applicationIdSuffix = ".$key"
                resValue("string", "fixture_name", label)
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
