import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Ο κωδικός του κλειδιού υπογραφής, έξω από το repo: android/own.properties
val own = Properties().apply {
    file("../own.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.kb.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.kb.app"
        minSdk = 28
        targetSdk = 34
        versionCode = (findProperty("code") as String?)?.toInt() ?: 13
        versionName = "0.13"
        // Από πού ενημερώνεται. Με -Pupdates=http://… δοκιμάζεται σε τοπικό διακομιστή.
        val updates = findProperty("updates") as String? ?: "https://github.com/ApollonGaitanos/my-keyboard/releases/latest/download/"
        buildConfigField("String", "UPDATES", "\"$updates\"")
        manifestPlaceholders["cleartext"] = updates.startsWith("http://").toString()
    }
    buildFeatures { buildConfig = true }
    signingConfigs {
        // Σταθερό κλειδί, ώστε κάθε νέα έκδοση να εγκαθίσταται πάνω στην προηγούμενη.
        create("own") {
            storeFile = file("../own.p12")
            storePassword = own.getProperty("password")
            keyAlias = "own"
            keyPassword = own.getProperty("password")
        }
    }
    buildTypes {
        release {
            // Χωρίς αυτό, η βιβλιοθήκη των ρυθμίσεων μεγαλώνει το APK κατά 10 MB.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "keep.pro")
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
    // Μόνο για τις οθόνες ρυθμίσεων· το ίδιο το πληκτρολόγιο ζωγραφίζεται χωρίς βιβλιοθήκες.
    implementation("com.google.android.material:material:1.14.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
