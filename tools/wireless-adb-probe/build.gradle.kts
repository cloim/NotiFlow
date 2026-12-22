plugins {
    id("com.android.application") version "8.5.2"
}

android {
    namespace = "com.cloimism.notiflow.adbprobe"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.cloimism.notiflow.adbprobe"
        minSdk = 31
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
    }
}
