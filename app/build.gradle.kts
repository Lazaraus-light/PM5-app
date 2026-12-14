import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.process.ExecOperations
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
}

val pm3Root = rootProject.layout.projectDirectory.dir("third_party/proxmark3")
val pm3Abis = providers.gradleProperty("pm3.abis").get().split(",").map { it.trim() }.filter { it.isNotEmpty() }

// MAJOR.MINOR.PATCH from gradle.properties -> versionCode MAJOR*10000 + MINOR*100 + PATCH,
// which only ever grows as long as MINOR and PATCH stay below 100.
val appVersion = providers.gradleProperty("app.version").get()
val appVersionCode = Regex("""(\d+)\.(\d+)\.(\d+)""").matchEntire(appVersion)?.destructured
    ?.let { (major, minor, patch) ->
        require(minor.toInt() < 100 && patch.toInt() < 100) { "app.version $appVersion: MINOR and PATCH must be below 100" }
        major.toInt() * 10000 + minor.toInt() * 100 + patch.toInt()
    } ?: error("app.version must be MAJOR.MINOR.PATCH, got '$appVersion'")

// Output files are PM5-debug.apk / PM5-release.apk.
base { archivesName = "PM5" }

android {
    namespace = "io.github.lazaraus.pm5app"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "io.github.lazaraus.pm5app"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersion
        ndk { abiFilters += pm3Abis }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        // Optional real release key, supplied via environment (CI secrets or local shell).
        val ks = System.getenv("PM5_KEYSTORE")
        // Set by the release workflow on v* tags: never publish a debug-signed release.
        if (System.getenv("PM5_REQUIRE_RELEASE_KEY") == "true" && (ks.isNullOrBlank() || !file(ks).exists())) {
            error("PM5_REQUIRE_RELEASE_KEY is set but PM5_KEYSTORE does not point to a keystore")
        }
        if (!ks.isNullOrBlank() && file(ks).exists()) {
            create("release") {
                storeFile = file(ks)
                storePassword = System.getenv("PM5_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("PM5_KEY_ALIAS")
                keyPassword = System.getenv("PM5_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Fall back to the debug key so a release APK is always installable for sideloading.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    // The simulated Proxmark5 + BWM is shared by JVM unit tests and on-device tests.
    sourceSets {
        getByName("test").kotlin.srcDir("src/sharedTest/java")
        getByName("androidTest").kotlin.srcDir("src/sharedTest/java")
    }

    testOptions {
        unitTests.all {
            it.systemProperty("pm3.root", pm3Root.asFile.absolutePath)
            it.systemProperty("repo.root", rootProject.projectDir.absolutePath)
            it.inputs.file(rootProject.layout.projectDirectory.file("tools/pm3-contract/contract.c"))
            it.inputs.file(pm3Root.file("include/pm3_cmd.h"))
        }
    }

    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt") }
    }

    packaging {
        jniLibs {
            // The proxmark3 client is an executable shipped as libproxmark3.so; it must be
            // extracted to nativeLibraryDir (the only exec-allowed app location).
            useLegacyPackaging = true
            // Prefer our 16 KB-aligned build of libtermux.so over the AAR's prebuilt copy.
            pickFirsts += "**/libtermux.so"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.termux.terminal.view)
    implementation(libs.termux.terminal.emulator)

    // AGP runs lint with its own classpath, which the root buildscript constraints don't
    // reach; raise the same vulnerable packages there (#26).
    constraints {
        libs.bundles.buildfix.get().forEach { lib ->
            add("androidLintTool", lib) { because("Dependabot alert on the older version (#21, #26)") }
        }
    }

    testImplementation(libs.junit)
    testImplementation(libs.json)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}

/** Cross-compiles the Iceman proxmark3 client with the NDK for every configured ABI. */
abstract class BuildPm3Client : DefaultTask() {
    @get:Input abstract val abis: ListProperty<String>
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:InputFile @get:PathSensitive(PathSensitivity.RELATIVE) abstract val script: RegularFileProperty
    @get:Internal abstract val sdkDir: DirectoryProperty
    @get:Internal abstract val ndkDir: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @get:Inject abstract val execOps: ExecOperations

    @TaskAction
    fun build() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        for (abi in abis.get()) {
            execOps.exec {
                commandLine("bash", script.get().asFile.absolutePath, abi, out.absolutePath)
                environment("ANDROID_HOME", sdkDir.get().asFile.absolutePath)
                environment("ANDROID_NDK_HOME", ndkDir.get().asFile.absolutePath)
            }
        }
    }
}

/** Copies dictionaries, resources and Lua/cmd scripts into generated assets. */
abstract class StagePm3Assets : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:InputFile @get:PathSensitive(PathSensitivity.RELATIVE) abstract val script: RegularFileProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @get:Inject abstract val execOps: ExecOperations

    @TaskAction
    fun stage() {
        execOps.exec {
            commandLine("bash", script.get().asFile.absolutePath, outputDir.get().asFile.absolutePath)
        }
    }
}

val buildPm3Client = tasks.register<BuildPm3Client>("buildPm3Client") {
    abis.set(pm3Abis)
    script.set(rootProject.layout.projectDirectory.file("scripts/build-pm3-client.sh"))
    sources.from(
        pm3Root.dir("common"), pm3Root.dir("common_fpga"), pm3Root.dir("include"),
        fileTree(pm3Root.dir("client")) {
            include("CMakeLists.txt", "*.cmake", "src/**", "include/**", "deps/**")
            exclude("deps/linenoise/**", "deps/linenoise.cmake")
        },
    )
    sdkDir.set(androidComponents.sdkComponents.sdkDirectory)
    ndkDir.set(androidComponents.sdkComponents.ndkDirectory)
    outputDir.set(layout.buildDirectory.dir("pm3/jniLibs"))
}

val stagePm3Assets = tasks.register<StagePm3Assets>("stagePm3Assets") {
    script.set(rootProject.layout.projectDirectory.file("scripts/stage-pm3-assets.sh"))
    sources.from(
        pm3Root.file("include/pm3_cmd.h"),
        fileTree(pm3Root.dir("client")) {
            include("dictionaries/**", "resources/**", "luascripts/**", "lualibs/**", "cmdscripts/**", "*.awk")
        },
    )
    outputDir.set(layout.buildDirectory.dir("pm3/assets"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addGeneratedSourceDirectory(buildPm3Client, BuildPm3Client::outputDir)
        variant.sources.assets?.addGeneratedSourceDirectory(stagePm3Assets, StagePm3Assets::outputDir)
    }
}
