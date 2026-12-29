plugins { id("com.android.application") }
android {
    namespace = "com.example.visualautomation"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.example.visualautomation"
        versionName = "1.0.0"
        versionCode = 21
        minSdk = 26
        targetSdk = 35
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    testImplementation("junit:junit:4.13.2")
}
