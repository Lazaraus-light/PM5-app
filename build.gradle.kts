// Raise vulnerable packages on the build classpath (AGP and the Kotlin Gradle plugin pull in
// older ones; #21). Constraints only change versions, they add nothing. Versions live in
// gradle/libs.versions.toml (buildfix-*), where Dependabot keeps them current.
buildscript {
    dependencies {
        constraints {
            listOf(
                libs.buildfix.bcprov, libs.buildfix.bcpkix, libs.buildfix.bcutil,
                libs.buildfix.guava, libs.buildfix.jose4j, libs.buildfix.jdom2,
                libs.buildfix.commons.lang3, libs.buildfix.httpclient,
                libs.buildfix.kotlin.gradle.plugin,
            ).forEach { lib ->
                classpath(lib) { because("Dependabot alert on the older version (#21)") }
            }
        }
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
}
