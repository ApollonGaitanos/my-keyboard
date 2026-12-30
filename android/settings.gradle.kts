pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
// Ο καθρέφτης της Google για το Maven Central, που βάζει όρια σε κοινόχρηστα δίκτυα.
dependencyResolutionManagement { repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2"); mavenCentral() } }
rootProject.name = "Keyboard"
include(":app")
