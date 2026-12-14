// Raise vulnerable packages on the build classpath (AGP and the Kotlin Gradle plugin pull in
// older ones; #21). Constraints only change versions, they add nothing. Versions live in
// gradle/libs.versions.toml (buildfix-*, bundle "buildfix"), where Dependabot keeps them
// current. app/build.gradle.kts applies the same bundle to AGP's lint classpath.
buildscript {
    dependencies {
        constraints {
            libs.bundles.buildfix.get().forEach { lib ->
                classpath(lib) { because("Dependabot alert on the older version (#21)") }
            }
        }
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
}
