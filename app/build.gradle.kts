@file:Suppress("UnstableApiUsage")

import java.util.Properties
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.CommandLineArgumentProvider

val commitHash: String by lazy {
    providers
        .exec { commandLine("git").args("rev-parse", "--short", "HEAD").workingDir(projectDir) }
        .standardOutput
        .asText
        .get()
        .trim()
}

// In-app "What's New": bundle the per-release notes into the APK as assets so they're available
// offline in-app. Generated during the Gradle build (see the syncChangelogAssets task), so an
// F-Droid source build produces it identically.
//
// Two sources, because F-Droid truncates its "What's New" listing at 500 chars but the in-app
// dialog has no such limit:
//   - fastlane/.../changelogs/<versionCode>.txt — the short (<=500) summary F-Droid shows.
//   - whatsnew/<versionCode>.txt               — the full in-app notes (optional, no limit).
// The task copies the fastlane summary, then overlays the full version when one exists, so the app
// shows the richer text while F-Droid keeps the short summary.
val changelogSource = rootProject.file("fastlane/metadata/android/en-US/changelogs")
val fullChangelogSource = rootProject.file("whatsnew")

plugins {
    alias(libs.plugins.android.application)
    id("dev.yashgarg.qbit.kotlin-android")
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt)
}

// Copies the fastlane changelog notes into a generated assets dir as assets/changelogs/*.txt.
// Declared after the plugins block (Gradle requires that block to come first). See usage below.
abstract class SyncChangelogAssets : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val source: DirectoryProperty

    // Full in-app notes overlaid on top of the fastlane summary; optional (older versions have
    // none).
    @get:InputDirectory
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val fullSource: DirectoryProperty

    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun sync() {
        val dest = outputDir.get().asFile.resolve("changelogs")
        dest.deleteRecursively()
        dest.mkdirs()
        source
            .get()
            .asFile
            .listFiles { file -> file.extension == "txt" }
            ?.forEach { file ->
                file.copyTo(dest.resolve(file.name), overwrite = true)
            }
        // Overlay the full in-app notes where present, so the app shows the richer text while
        // F-Droid keeps the short fastlane summary.
        val full = fullSource.orNull?.asFile
        if (full != null && full.isDirectory) {
            full
                .listFiles { file -> file.extension == "txt" }
                ?.forEach { file -> file.copyTo(dest.resolve(file.name), overwrite = true) }
        }
    }
}

abstract class MockitoAgentArguments : CommandLineArgumentProvider {
    @get:Classpath abstract val agent: ConfigurableFileCollection

    override fun asArguments() = listOf("-javaagent:${agent.singleFile.absolutePath}")
}

android {
    namespace = "dev.yashgarg.qbit"
    ndkVersion = libs.versions.ndk.get()
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        // Distinct from upstream (namespace stays dev.yashgarg.qbit) so this fork can be
        // installed alongside the original app.
        applicationId = "dev.acamol.qbit"
        minSdk = 28
        targetSdk = 37
        versionCode = 24
        versionName = "2.2.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Release signing via a gitignored keystore.properties (never committed).
    val keystorePropsFile = rootProject.file("keystore.properties")
    if (keystorePropsFile.exists()) {
        val keystoreProps = Properties().apply { keystorePropsFile.inputStream().use { load(it) } }
        signingConfigs {
            register("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
        buildTypes.getByName("release") { signingConfig = signingConfigs.getByName("release") }
    }

    buildTypes {
        create("preview") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".preview"
            versionNameSuffix = "-preview-$commitHash"
            matchingFallbacks += listOf("debug")
        }

        getByName("release") {
            isShrinkResources = true
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }

        create("benchmark") {
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            isDebuggable = false
        }
    }

    androidComponents {
        beforeVariants {
            if (it.name.contains("benchmark", true)) {
                it.enable = false
            }
        }
    }

    // The in-app language picker switches locale at runtime, which only works if every translation
    // is present in the installed app. Releases here are APKs, so they always are - this keeps that
    // true for anyone building an App Bundle, where Play would otherwise ship only the device
    // language and leave the picker with nothing to switch to.
    bundle { language { enableSplit = false } }

    lint {
        abortOnError = true
        checkReleaseBuilds = false
        warningsAsErrors = true
        disable.add("PluralsCandidate")
        // Dependency freshness is managed by Dependabot, so don't fail the build on these
        // "a newer version is available" checks (they'd also recur after every Dependabot bump).
        disable.add("GradleDependency")
        disable.add("NewerVersionAvailable")
        disable.add("AndroidGradlePluginVersion")
        baseline = file("lint-baseline.xml")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/*.kotlin_module"
            excludes += "**/kotlin/**"
            excludes += "**/*.txt"
            excludes += "**/*.xml"
            excludes += "**/*.properties"
        }
    }
}

// initWith copies build settings, but not debug-only dependency configurations.
configurations.named("previewImplementation") {
    extendsFrom(configurations.getByName("debugImplementation"))
}

// Register the changelog sync as a generated assets dir on every variant.
// addGeneratedSourceDirectory
// carries the task dependency automatically, so the notes are present for any build — including
// F-Droid's `assembleRelease` — without relying on task ordering.
val syncChangelogAssets =
    tasks.register<SyncChangelogAssets>("syncChangelogAssets") {
        source.fileValue(changelogSource)
        if (fullChangelogSource.isDirectory) fullSource.fileValue(fullChangelogSource)
    }

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(
            syncChangelogAssets,
            SyncChangelogAssets::outputDir,
        )
    }
}

// Derived from versionName so the APK filename can't drift from the version the app reports.
base.archivesName.set("dev.acamol.qbit-${android.defaultConfig.versionName}-$commitHash")

// Hilt's aggregating javac task bundles a kotlin-metadata-jvm that can lag behind the
// Kotlin compiler; pin it to the compiler version so newer metadata can be read.
configurations.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin" && requested.name == "kotlin-metadata-jvm") {
            useVersion(libs.versions.kotlin.get())
        }
    }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

val mockitoAgent =
    configurations.create("mockitoAgent") {
        isCanBeConsumed = false
        isTransitive = false
    }

// Mockito's inline mock maker appends to the bootstrap classpath, which is incompatible with CDS.
tasks.withType<Test>().configureEach {
    jvmArgs("-Xshare:off")
    jvmArgumentProviders.add(
        objects.newInstance<MockitoAgentArguments>().apply { agent.from(mockitoAgent) },
    )
}

dependencies {
    add(mockitoAgent.name, libs.mockito.core)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore)
    implementation(libs.androidx.lifecycle.ktx)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work.ktx)
    implementation(libs.androidx.hilt.work)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    ksp(libs.androidx.hilt.compiler)

    implementation(libs.bundles.compose)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.navigation)
    implementation(libs.compose.hilt.navigation)
    implementation(libs.compose.lifecycle.runtime)

    implementation(libs.google.material)
    implementation(libs.google.dagger.hilt)
    ksp(libs.google.dagger.hilt.compiler)

    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.logging)
    implementation(libs.kotlinx.serialization)

    implementation(projects.uiCompose)
    implementation(projects.common)
    implementation(projects.clientWrapper.client)
    implementation(projects.clientWrapper.models)

    debugImplementation(libs.tools.leakcanary)
    implementation(libs.tools.kotlin.result)
    implementation(libs.tools.kotlin.result.coroutines)
    implementation(libs.tools.okhttp.tls)
    debugImplementation(libs.tools.whatthestack)

    testImplementation(libs.bundles.testing)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.tools.okhttp.tls)
    testImplementation(libs.tools.mockwebserver)
}
