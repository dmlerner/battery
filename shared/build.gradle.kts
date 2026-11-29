// Android library shared by :wear and :mobile: battery reading, sample log, periodic sampler.
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.batteryleft.shared"
    compileSdk = 35

    defaultConfig {
        minSdk = 30
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    api(project(":core"))
    api("androidx.work:work-runtime-ktx:2.9.1")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
