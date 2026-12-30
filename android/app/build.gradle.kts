plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.kb.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.kb.app"
        minSdk = 28
        targetSdk = 34
        versionCode = 4
        versionName = "0.4"
    }
    signingConfigs {
        // Σταθερό κλειδί, ώστε κάθε νέα έκδοση να εγκαθίσταται πάνω στην προηγούμενη.
        create("own") {
            storeFile = file("../own.jks")
            storePassword = "keyboard"
            keyAlias = "own"
            keyPassword = "keyboard"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("own")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // Τα τεστ τρέχουν με την πραγματική μηχανή, χτισμένη για τον υπολογιστή.
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("java.library.path", rootDir.resolve("../target/host/release").path)
            it.systemProperty("shots", rootDir.resolve("build/shots").path)
            it.doFirst { rootDir.resolve("build/shots").mkdirs() }
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
            it.maxHeapSize = "2g"
            it.testLogging { showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
        }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
