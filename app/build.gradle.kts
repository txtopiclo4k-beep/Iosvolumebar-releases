plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
val vc = (project.findProperty("vc") as String?)?.toIntOrNull() ?: 1
android {
    namespace = "com.example.iosvolume"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.example.iosvolume"
        minSdk = 26
        targetSdk = 34
        versionCode = vc
        versionName = "3.$vc"
    }
    signingConfigs {
        create("rel") {
            storeFile = rootProject.file("release.p12")
            storeType = "pkcs12"
            storePassword = "iosvolume"
            keyAlias = "key"
            keyPassword = "iosvolume"
        }
    }
    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.getByName("rel")
            isMinifyEnabled = false
        }
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    compileOnly(project(":xstub"))
}
