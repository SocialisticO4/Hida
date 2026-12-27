import com.android.build.api.artifact.SingleArtifact
import java.util.Properties
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Release signing. hida-android/key.properties (git-ignored, see key.properties.example) points at
// the keystore that signed v2.0.0. Without it a release build falls back to the debug key so it
// still builds, but that APK CANNOT install over an installed Hida and must never be handed out:
// reinstalling deletes the user's vault.
val keyPropertiesFile = rootProject.file("key.properties")
val hasReleaseKey = keyPropertiesFile.exists()

android {
    // Never change: the installed v2.0.0 (same package, same key) must update in place.
    namespace = "app.hida.vault"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "app.hida.vault"
        minSdk = 26
        targetSdk = 37
        // Only ever goes up. v2.0.0 = 2, the React Native 2.2.0 = 4.
        versionCode = 12
        versionName = "3.4.8"
        buildConfigField("boolean", "SPEED_CHECK", "false")
    }

    androidResources {
        // English only; also drops the translations AndroidX and Material bundle.
        localeFilters += listOf("en")
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                val keyProperties = Properties().apply { keyPropertiesFile.inputStream().use { load(it) } }
                val ksPath = keyProperties["storeFile"] as String
                val ksFile = file(ksPath)
                storeFile = if (ksFile.exists()) ksFile else rootProject.file(ksPath)
                storePassword = keyProperties["storePassword"] as String
                keyAlias = keyProperties["keyAlias"] as String
                keyPassword = keyProperties["keyPassword"] as String
            }
        }
    }

    buildTypes {
        debug {
            // The debug build is a separate app ("Hida debug", app.hida.vault.debug) that installs
            // beside the real one and never holds a real vault. It starts with Block
            // screenshots off (see CAPTURE_BLOCKED_BY_DEFAULT), so the UI can be looked at while it is
            // being worked on. Release is unaffected.
            applicationIdSuffix = ".debug"
        }
        release {
            // R8: shrink, optimize, obfuscate. Resource shrinking drops unused resources.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // `assembleRelease -PspeedCheck`: the optimised app under the debug twin's name and key, to
            // measure speed on a phone over the twin's own vault. Debug builds are far slower.
            val speedCheck = providers.gradleProperty("speedCheck").isPresent
            if (speedCheck) applicationIdSuffix = ".debug"
            buildConfigField("boolean", "SPEED_CHECK", "$speedCheck")
            signingConfig = if (speedCheck) {
                signingConfigs.getByName("debug")
            } else if (hasReleaseKey) {
                signingConfigs.getByName("release")
            } else {
                logger.warn(
                    "WARNING: hida-android/key.properties not found. This release APK is signed with the " +
                        "DEBUG key: it cannot update an installed Hida and must not be handed out."
                )
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        checkReleaseBuilds = true
        // Security checks fail the build.
        error += setOf(
            "AllowBackup",
            "ExportedContentProvider",
            "ExportedReceiver",
            "ExportedService",
            "SetWorldReadable",
            "SetWorldWritable",
            "WorldReadableFiles",
            "WorldWriteableFiles",
        )
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        // The merged manifest and the app's resources, for the tests that start the real screens.
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            // Robolectric downloads its Android runtime from Maven Central on first use. Where
            // that is unreachable, name a mirror: -ProbolectricRepo=https://... (or in
            // ~/.gradle/gradle.properties).
            providers.gradleProperty("robolectricRepo").orNull?.let {
                test.systemProperty("robolectric.dependency.repo.url", it)
            }
        }
    }

    dependenciesInfo {
        // No dependency metadata block (encrypted with Google's key) in the APK.
        includeInApk = false
        includeInBundle = false
    }

    packaging {
        jniLibs {
            // Hida ships no native code (see gradle/libs.versions.toml). The only .so its
            // dependencies bring is androidx.graphics:graphics-path's, pulled in by Compose UI.
            // It is loaded only when a Compose PathIterator is created: Path.iterator(),
            // PathHitTester, PathEasing, Path.divide() / computeDirection(), Path.toSvg().
            // No library Hida uses calls those (checked 2026-12-04 in ui, foundation, material3,
            // animation, Coil, Media3, navigation), and Hida's own code must not either:
            // proguard-rules.pro makes R8 fail the release build if anything reaches it
            // (-checkdiscard), and verifyApkHasNoNativeLibsRelease checks the finished APK.
            excludes += "**/libandroidx.graphics.path.so"
        }
    }
}

// Release guard for "no native code": after assembleRelease (or on its own), fails if the
// release APK contains any lib/ entry. It reads AGP's public APK artifact, so it cannot silently
// check the wrong file. proguard-rules.pro adds the matching R8 check (-checkdiscard) that nothing
// reaches the code needing graphics-path's excluded library.
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val variantName = variant.name.replaceFirstChar { it.uppercase() }
        val apkDir = variant.artifacts.get(SingleArtifact.APK)
        val apkCheck = tasks.register("verifyApkHasNoNativeLibs$variantName") {
            description = "Fails if the release APK contains a native library."
            inputs.dir(apkDir)
            doLast {
                val apks = apkDir.get().asFile.walkTopDown().filter { it.extension == "apk" }.toList()
                if (apks.isEmpty()) throw GradleException("No APK found in ${apkDir.get().asFile}")
                for (apk in apks) {
                    ZipFile(apk).use { zip ->
                        val libs = zip.entries().asSequence().map { it.name }.filter { it.startsWith("lib/") }.toList()
                        if (libs.isNotEmpty()) {
                            throw GradleException("${apk.name} contains native libraries (Hida ships none): $libs")
                        }
                    }
                }
            }
        }
        tasks.configureEach {
            if (name == "assemble$variantName") finalizedBy(apkCheck)
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    // ui/theme/SeedColorScheme.kt: the colour scheme from the phone's accent colour (pure Kotlin).
    implementation(libs.material.color.utilities)

    implementation(libs.androidx.biometric)
    implementation(libs.androidx.security.crypto)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.coil.compose)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui.compose)
    // Grid pictures for videos the platform can't read but the player can (AVI, FLV, MPEG-2 PS); pure Java.
    implementation(libs.androidx.media3.inspector.frame)
    // SVG documents in the vault viewer (pure Java).
    implementation(libs.androidsvg)

    // core/: pure-Java Argon2id (no native library), and JVM unit tests for the vault logic.
    implementation(libs.bouncycastle.bcprov)
    testImplementation(libs.junit)
    // The vault safety tests (auto-lock, import/export/delete) need a Context, files and content
    // providers: Robolectric gives them on the JVM. Test classpath only.
    testImplementation(libs.robolectric)
    // Drives the real screens in those tests (typing the PIN, letting the idle countdown run out).
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
}
