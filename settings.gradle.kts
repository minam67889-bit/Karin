// Karin — module graph per docs/MODULE_BOUNDARIES.md
pluginManagement {
    repositories {
        google()
        // Google's official mirror of Maven Central. repo1 rate-limits shared CI runner IPs (HTTP 429,
        // KI-16), and a throttled repository is a failed build, not a slow one. `prefer-central-mirror.sh`
        // removes this line when the mirror itself cannot be reached, leaving repo1 as the fallback.
        maven("https://maven-central.storage-download.googleapis.com/maven2")
        maven("https://repo1.maven.org/maven2")
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2")
        maven("https://repo1.maven.org/maven2")
    }
}

rootProject.name = "karin"

include(
    ":app",

    // domain / shared
    ":core-common",
    ":core-domain",

    // infrastructure
    ":core-crypto",
    ":core-data",
    ":core-data-search",
    ":core-data-vector",
    ":core-pipeline",
    ":core-platform",

    // engines
    ":engine-llm",
    ":engine-embed",
    ":engine-speech",

    // product logic
    ":memory",
    ":agent",
    ":sync-telegram",
)
