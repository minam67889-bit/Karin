// Root build. No plugins applied here; each module opts in.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
}

// ── CI gate: fail the build if a forbidden licence sneaks into the graph ────
// Offline variant lives in scripts/check-invariants.sh (telemetry/cloud SDK scan).
tasks.register("licenceGate") {
    group = "verification"
    description = "Fails if any shipped dependency is outside the allowlist (docs/DEPENDENCIES.md §4)."
    doLast {
        val allowed = setOf(
            "Apache-2.0", "MIT", "BSD-2-Clause", "BSD-3-Clause", "BSL-1.0",
            "MPL-2.0", "Zlib", "ISC", "Unicode-3.0",
        )
        // Real implementation resolves the configuration and inspects POM licences.
        // Kept as a stub until the toolchain exists (see KNOWN_ISSUES.md KI-01).
        logger.lifecycle("licenceGate: allowlist = $allowed (resolution pending toolchain)")
    }
}
