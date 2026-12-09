// Karin — module graph per docs/MODULE_BOUNDARIES.md
pluginManagement {
    repositories {
        google()
        // repo1 is the canonical Central host; repo.maven.apache.org rate-limits CI runners (429).
        maven("https://repo1.maven.org/maven2")
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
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
