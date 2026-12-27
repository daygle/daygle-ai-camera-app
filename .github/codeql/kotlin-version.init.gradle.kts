// Applied only by .github/workflows/codeql.yml.
//
// CodeQL cannot read the newest Kotlin releases straight away and fails with "Kotlin version ...
// is too recent". This lowers the catalog's `kotlin` version for the CodeQL build only; every other
// build keeps the version in gradle/libs.versions.toml.
//
// Raise it as CodeQL adds support, or delete this file and the --init-script option once CodeQL
// supports the catalog version:
// https://codeql.github.com/docs/codeql-overview/supported-languages-and-frameworks/
val codeqlKotlinVersion = "2.4.21"

settingsEvaluated {
    dependencyResolutionManagement.versionCatalogs
        .maybeCreate("libs")
        .version("kotlin", codeqlKotlinVersion)
}
