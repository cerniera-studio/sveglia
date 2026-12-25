plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.cerniera.sveglia"
    // 36 (3 Dec 2026): Health Connect 1.1.0 needs it to compile; the target stays 35
    compileSdk = 36

    defaultConfig {
        applicationId = "com.cerniera.sveglia"
        // Android 12: the hinge angle sensor
        minSdk = 31
        targetSdk = 35
        // Each GitHub build gets a higher number so it installs as an update
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
    }

    // One fixed key for every build, so new APKs install over the old one (new key 23 Nov 2026).
    // The key file is encrypted; its password lives only in the cerniera-studio org secret
    // CERNIERA_SIGNING_PASSWORD, which the build workflow passes in. Without it (a local build)
    // Android's own debug key is used, and that APK will not install over the phone's copy.
    val signingPassword = System.getenv("CERNIERA_SIGNING_PASSWORD")
    signingConfigs {
        if (!signingPassword.isNullOrBlank()) getByName("debug") {
            storeFile = rootProject.file("signing/sveglia-2026.p12")
            storeType = "pkcs12"
            storePassword = signingPassword
            keyAlias = "sveglia"
            keyPassword = signingPassword
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation(project(":kit"))
    // Flex mode (25 Dec 2026): the real fold, read from the system as Cielo reads it
    implementation("androidx.window:window:1.3.0")
    implementation("androidx.window:window-java:1.3.0")
    // Last night's sleep for Mattina (3 Dec 2026): Samsung Health writes it to Health Connect
    implementation("androidx.health.connect:connect-client:1.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // Mattina's rules are tested on the JVM: gradle :app:testDebugUnitTest
    testImplementation("junit:junit:4.13.2")
    // Accordo: the forecast's parse is tested on the JVM, where Android's org.json is only a stub
    testImplementation("org.json:json:20240303")
}
