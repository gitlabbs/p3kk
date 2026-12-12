import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

// PS3K UI module.
//
// PS3K's Compose UI running on the RPCS3 core. Deliberately much simpler than
// PS3K's own build file, which is replaced wholesale rather than edited:
//
//  * externalNativeBuild builds ONLY the JNI glue (src/main/cpp), which is small.
//    The emulator CORE is a prebuilt libps3k-core.so (upstream RPCS3 via
//    android/configure.sh) that the glue dlopen()s at runtime -- building that
//    from Gradle would drag LLVM into every sync.
//  * NO product flavors, no PGO, no dual page-size cores - all the PS2 emulator-specific.
//
// The source package stays com.ps3k on purpose: renaming 129 files buys
// nothing and risks silent breakage. applicationId is what identifies the app.

android {
    namespace = "com.ps3k"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.ps3k"
        // Set per variant by android/build-variants.sh: 33 for the A13 build (NDK 28), 35 for
        // the A15 build (NDK 29). The core is compiled against the matching API, so these must
        // agree -- an APK that installs below its core's target is a dlopen failure at boot.
        minSdk = (project.findProperty("ps3k.minSdk") as String?)?.toInt() ?: 36
        targetSdk = 37
        // Updates install over the previous build only when two things hold: the SAME signing key
        // (the committed dev key below) and a HIGHER versionCode. CI passes the run number.
        versionCode = (project.findProperty("ps3k.versionCode") as String?)?.toInt() ?: 1
        versionName = (project.findProperty("ps3k.versionName") as String?) ?: "0.1.0-dev"

        // STORAGE_ALL_FILES gates the all-files storage path in onboarding. One distribution only
        // (sideloaded APK), so it is always on; MANAGE_EXTERNAL_STORAGE is in the main manifest.
        buildConfigField("boolean", "STORAGE_ALL_FILES", "true")

        ndk {
            // The core is arm64-only.
            abiFilters.add("arm64-v8a")
        }

        // Builds the JNI glue (libps3k-jni.so) only. The emulator core is NOT
        // built here -- it is a prebuilt in jniLibs, produced separately by
        // android/configure.sh + ninja, because it needs LLVM and a ~40 minute
        // build that has no business running on every Gradle sync.
        externalNativeBuild {
            cmake {
                // c++_static, matching the CORE (which is also static) and the
                // 0.1 build that ran on device. The glue and the core exchange
                // std::string/std::string_view across the .so boundary, so this
                // is not a free choice -- mixing STLs there is the officially
                // unsupported case, and the static/static pairing is the one
                // already proven to work.
                arguments += listOf("-DANDROID_STL=c++_static")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.30.5"
        }
    }

    // Reads android/ps3k-ui/keystore.properties when it exists:
    //
    //     storeFile=/absolute/path/to/upload.jks
    //     storePassword=...
    //     keyAlias=upload
    //     keyPassword=...
    //
    // Absent, only the debug key exists and release builds stay sideload-only. The file is
    // gitignored and nothing here echoes its contents.
    signingConfigs {
        // The dev key, committed on purpose: every build is signed with it, wherever it is built,
        // so a new build installs over the old one without uninstalling (an uninstall would also
        // wipe the games kept in the app's own folder). Anyone can sign with a published key, so
        // this is for development only. Release signing (a secret key) replaces it later, and
        // that switch needs one reinstall, so back up the data first.
        create("ps3kDev") {
            storeFile = rootProject.file("ps3k-dev.jks")
            storePassword = "ps3k-dev"
            keyAlias = "ps3k-dev"
            keyPassword = "ps3k-dev"
        }

        val props = rootProject.file("keystore.properties")

        if (props.exists()) {
            val k = Properties().apply { props.inputStream().use { load(it) } }

            create("upload") {
                storeFile = file(k.getProperty("storeFile"))
                storePassword = k.getProperty("storePassword")
                keyAlias = k.getProperty("keyAlias")
                keyPassword = k.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("ps3kDev")
        }
        release {
            // Off for the Play bundle, on for GitHub APKs.
            //
            // Not a preference: AGP 9.2.1's R8 writes its mapping as mapping.prt, a compressed
            // per-class archive, while packageBundle still demands a plain mapping.txt, so an
            // AAB cannot be built with R8 enabled at all. Set by build-play-aab.sh.
            //
            // The cost is small and there is precedent: PS3K ships its Play build with minify
            // off entirely, and here a 94 MB native core dominates a 76 MB APK, so shrinking the
            // Kotlin saves comparatively little.
            //
            // A gradle property rather than the variant API, matching how ps3k.minSdk is
            // already threaded through by build-variants.sh.
            val noMinify = project.hasProperty("ps3k.noMinify")
            isMinifyEnabled = !noMinify
            isShrinkResources = !noMinify
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // The upload key when one is configured, the debug key otherwise.
            //
            // GitHub APKs are deliberately debug-signed so an alpha stays sideloadable without
            // the upload key present. Play rejects a debug-signed bundle outright, so
            // build-play-aab.sh refuses to run without keystore.properties.
            //
            // The file is gitignored (*.jks, keystore.properties) and read at build time, so no
            // credential is ever in the repo or on a command line.
            // The upload key ONLY when explicitly asked for, which build-play-aab.sh does.
            //
            // Opt-in rather than "use it if it exists": once the keystore was created, every
            // release build silently started using it, and a differently-signed APK cannot be
            // installed over an existing one. That turns a sideload build into something testers
            // cannot install, and the error Android shows says nothing about signatures. It was
            // being worked around by hiding keystore.properties by hand before each build, which
            // is exactly the kind of step that gets forgotten once.
            signingConfig = if (project.hasProperty("ps3k.uploadSigning")) {
                signingConfigs.findByName("upload")
                    ?: throw GradleException("ps3k.uploadSigning set but keystore.properties is missing")
            } else {
                signingConfigs.getByName("ps3kDev")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // No kotlinOptions block: it was removed in Kotlin 2.x, and the Kotlin
    // jvmTarget is taken from compileOptions above.

    buildFeatures {
        compose = true
        buildConfig = true
        viewBinding = true
    }

    packaging {
        // The core .so is dlopen()ed by path, so it must be extracted by the installer.
        jniLibs.useLegacyPackaging = true
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

// The APKs compress the app's dex files as well, the way the native libraries above already
// are: a sideloaded APK is downloaded exactly as built, so this takes about 4 MB off the download.
// Android unpacks the code at install, which costs about as much on the device, and it is the
// packaging every app used before AGP started storing dex uncompressed.
androidComponents {
    onVariants { variant ->
        variant.packaging.dex.useLegacyPackaging.set(true)
    }
}

dependencies {
    implementation(libs.androidx.browser)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)

    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.material3)
    implementation(libs.composeIcons.fontAwesome)
    implementation(libs.composeIcons.lineAwesome)

    implementation(libs.kotlin.reflect)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.documentfile)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif) // animated GIF / WebP / APNG (library background)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    // The com.ps3k.bridge.core binding layer persists library and firmware state with
    // kotlinx-serialization.
    implementation(libs.kotlinxSerializationJson)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

// AGP emits a Compose "group mapping" diagnostic artifact on release builds, which
// needs org.jetbrains.kotlin:compose-group-mapping from the network. It is a
// tooling aid with no effect on the APK, and its absence fails the whole build, so
// turn it off rather than take a network dependency for it.
tasks.matching { it.name.contains("ComposeMapping") }.configureEach { enabled = false }
