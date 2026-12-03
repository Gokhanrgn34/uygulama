plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.ridetrackpro"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.ridetrackpro"
        minSdk = 26
        targetSdk = 35
        versionCode = 26
        versionName = "2.6"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("com.google.mediapipe:tasks-vision:0.10.14")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    val camerax = "1.4.1"
    for (part in listOf("camera2", "lifecycle", "video", "view", "effects")) {
        implementation("androidx.camera:camera-$part:$camerax")
    }
}
