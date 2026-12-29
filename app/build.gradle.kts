// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

import com.android.build.api.artifact.SingleArtifact
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import java.util.Properties
import javax.inject.Inject

plugins {
    id("com.android.application")
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties()
keystoreProperties.apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

android {
    namespace = "com.unbolt.hub"
    // AndroidX core 1.19 requires compiling against API 37; runtime target stays 37.
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "com.unbolt.hub"
        minSdk = 24
        targetSdk = 37
        versionCode = 190
        versionName = "0.19.46"
        vectorDrawables.useSupportLibrary = true
        buildConfigField("String", "SITE_BASE", "\"https://www.getyahrootback.com\"")
        // Google Play variant flag: the play build type flips it to true.
        // It gates every self-update surface, which Play forbids.
        buildConfigField("boolean", "PLAY_BUILD", "false")
    }

    signingConfigs {
        if (keystorePropertiesFile.exists()) {
            create("release") {
                // Resolve like the rest of the family: env override, configured path, memory bank.
                val candidates = listOfNotNull(
                    System.getenv("UNBOLT_KEYSTORE"),
                    keystoreProperties.getProperty("storeFile"),
                    "keystore.properties",
                ).map { file(it) }
                storeFile = candidates.firstOrNull { it.exists() }
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                // v3 lets the key be rotated later without every user reinstalling;
                // today every APK was v2-only (v4 is install-session only, not shipped).
                enableV3Signing = true
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Side-by-side audit id (APK-AUDIT-PLAN): the deep WebView audit installs
            // this build next to the release app, so her data and install are untouched.
            applicationIdSuffix = ".audit"
            isMinifyEnabled = false
            ndk {
                // Emulator matrix only: `-Pemu` adds x86_64 so the x86_64 AVDs can run
                // the app. Release stays phone-only (see abiFilters in defaultConfig).
                if (project.hasProperty("emu")) abiFilters += listOf("x86_64")
            }
        }
        // Side-by-side audit variant for tools/apk-e2e.mjs: identical to debug
        // (WebView debugging is BuildConfig.DEBUG-gated) but with its own id so
        // installing it never touches the owner's release app or its data.
        create("e2e") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".e2e"
            versionNameSuffix = "-e2e"
        }
        release {
            // The launcher icon must stay the exact desktop icon bytes: no PNG
            // crunching.
            isCrunchPngs = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            vcsInfo.include = false
            // F-Droid builds without our keystore. Local release builds still sign
            // automatically when keystore.properties is present.
            signingConfig = if (project.hasProperty("unsigned")) {
                null
            } else {
                signingConfigs.findByName("release")
            }
        }

        // Google Play variant: identical app, Play-safe. The .play id and
        // the -play version name make it impossible to mistake for the full build.
        create("play") {
            initWith(getByName("release"))
            applicationIdSuffix = ".play"
            versionNameSuffix = "-play"
            buildConfigField("boolean", "PLAY_BUILD", "true")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
    }

    // Firmware loaders (Samsung prog_firehose .elf, ~16 MB across 17 files) belong
    // on the site, not inside the APK. The bundled pages link them by absolute URL
    // (tools/sync-site.sh rewrites those links), so the app keeps working without
    // the payloads. Measured 2026-11-22: excluding them removed ~16 MB.
    androidResources {
        ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:.*:!CVS:!thumbs.db:!picasa.ini:!*~:!*.elf"
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.dynamicanimation:dynamicanimation:1.0.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("androidx.core:core:1.19.1")
    // System splash handover (Android 12+ native, compatible down to API 21).
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.2")
    implementation("androidx.fragment:fragment:1.8.9")
    // Keystore-backed preferences (SecurePrefs). 1.1.0 is the stable, final
    // release; the API is deprecated upstream but still shipped and pinned here
    // deliberately, and it compiles against compileSdk 37.
    implementation("androidx.security:security-crypto:1.1.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

// Hub is a hybrid: the site's content ships inside the APK, copied on every
// build so the app can never render a stale page.
val syncSite by tasks.registering(Exec::class) {
    commandLine("bash", "${rootDir}/tools/sync-site.sh")
}
tasks.named("preBuild") { dependsOn(syncSite) }

/**
 * Google Play: the bundled site is a device-unlocking and rooting guide
 * (getyahrootback.com), which Play treats as instructions to circumvent security
 * protections. The Play APK therefore ships every asset except the bundled site;
 * the app still opens the live site in its WebView. This is an ASSETS transform on
 * the play variant only, so the full build keeps every page untouched.
 */
abstract class PlayAssets : DefaultTask() {
    @get:InputDirectory
    abstract val assets: DirectoryProperty

    @get:OutputDirectory
    abstract val filtered: DirectoryProperty

    @get:Inject
    abstract val fileSystem: FileSystemOperations

    @TaskAction
    fun filter() {
        fileSystem.sync {
            from(assets)
            into(filtered)
            exclude("site/**")
        }
    }
}

val playAssets by tasks.registering(PlayAssets::class) {
    description = "Removes the bundled rooting/unlocking site from the Play assets"
}

androidComponents {
    onVariants(selector().withBuildType("play")) { variant ->
        variant.artifacts.use(playAssets)
            .wiredWithDirectories(PlayAssets::assets, PlayAssets::filtered)
            .toTransform(SingleArtifact.ASSETS)
    }
}
