// Maven Central for GitHub Actions is restricted. Gradle will only switch to a warehouse at 404, and will not go down when the flow is limited
// So CI goes first on the Maven Central mirror; this machine goes first on the Maven Central, and the mirror ends only when it is not found (some networks are not connected to GCS).
// pluginManagement in settings starts with a separate request for value from the other block, and is judged separately.
pluginManagement {
    val gcs = "https://maven-central.storage-download.googleapis.com/maven2/"
    val ci = System.getenv("CI") == "true"
    repositories {
        google()
        if (ci) maven(gcs)
        mavenCentral()
        if (!ci) maven(gcs)
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    val gcs = "https://maven-central.storage-download.googleapis.com/maven2/"
    val ci = System.getenv("CI") == "true"
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        if (ci) maven(gcs)
        mavenCentral()
        if (!ci) maven(gcs)
    }
}
rootProject.name = "Ultron-Pro"
include(":core", ":app")
