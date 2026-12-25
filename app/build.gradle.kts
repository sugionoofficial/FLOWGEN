import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val localSecrets = Properties().apply {
    val localFile = rootProject.file("local.properties")
    if (localFile.exists()) localFile.inputStream().use { this.load(it) }
}
val supabaseUrl = localSecrets.getProperty("FLOWGEN_SUPABASE_URL", "")
val supabasePublishableKey = localSecrets.getProperty("FLOWGEN_SUPABASE_PUBLISHABLE_KEY", "")

// Release signing: ONLY from keystore.properties at the repo root, which CI
// writes from repository secrets (FLOWGEN_KEYSTORE_*). There is deliberately
// no committed fallback key — the previously committed key was public and
// was rotated at v0.5.99. Release packaging tasks fail closed below when no
// signing config is present; debug builds and unit tests are unaffected.
val releaseSigningProps = Properties().apply {
    val propsFile = rootProject.file("keystore.properties")
    if (propsFile.exists()) propsFile.inputStream().use { load(it) }
}
val releaseStoreFile: String? = releaseSigningProps.getProperty("storeFile")
    ?.takeIf { rootProject.file(it).exists() }

android {
    namespace = "com.flowgen.ai"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.flowgen.ai"
        minSdk = 26
        targetSdk = 36
        versionCode = 213
        versionName = "0.5.100"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // APK rilis hanya ABI ARM agar ukuran ONNX Runtime tetap kecil.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
        buildConfigField("String", "SUPABASE_URL", "\"$supabaseUrl\"")
        buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", "\"$supabasePublishableKey\"")
    }

    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = rootProject.file(releaseStoreFile)
                storePassword = releaseSigningProps.getProperty("storePassword")
                keyAlias = releaseSigningProps.getProperty("keyAlias")
                keyPassword = releaseSigningProps.getProperty("keyPassword")
                storeType = "PKCS12"
            }
        }
    }

    buildTypes {
        debug {
            // Sertakan x86_64 agar regression test media dapat dijalankan di emulator CI.
            ndk {
                abiFilters.clear()
                abiFilters.addAll(listOf("arm64-v8a", "armeabi-v7a", "x86_64"))
            }
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            // Never fall back to the debug key: without a release signing
            // config the packaging guard below fails the build instead of
            // silently producing a debug-signed (or unsigned) release.
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // API Media3 Transformer/Effect ditandai @UnstableApi.
        disable += "UnsafeOptInUsageError"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            // JavaMail Android (Admin Center → Mail): file lisensi ganda.
            excludes += "/META-INF/{LICENSE.md,NOTICE.md,LICENSE.txt,NOTICE.txt}"
        }
    }
}

// Fail closed: packaging a release without the secret signing config must
// error out, never fall back to the debug key or ship unsigned. Only the
// release packaging tasks are guarded, so assembleDebug, unit tests and
// lint keep working without any signing material.
val releasePackagingTasks = setOf(
    "assembleRelease",
    "bundleRelease",
    "packageRelease",
    "signReleaseBundle",
    "installRelease",
)
tasks.configureEach {
    if (name in releasePackagingTasks) {
        doFirst {
            val missing = listOf("storePassword", "keyAlias", "keyPassword")
                .filter { releaseSigningProps.getProperty(it).isNullOrBlank() }
            if (releaseStoreFile == null || missing.isNotEmpty()) {
                throw GradleException(
                    "Release signing is not configured (keystore.properties / " +
                        "FLOWGEN_KEYSTORE_* secrets missing" +
                        (if (missing.isNotEmpty()) "; missing: ${missing.joinToString()}" else "") +
                        "). Refusing to build a release without the release key."
                )
            }
        }
    }
}

// Resolve the exact Robolectric 4.14.1 SDK jars through Gradle's repositories and
// cache, not a second Maven downloader inside each test JVM. SDK 28 is used by
// the @Config tests; SDK 35 supplies Robolectric's compile-time system resources.
// Separate configurations avoid Gradle selecting only the newer of two versions
// of android-all-instrumented. These are test inputs, never APK dependencies.
val robolectricSdkConfigurations = mapOf(
    28 to "9-robolectric-4913185-2-i7",
    35 to "15-robolectric-12650502-i7"
).map { (sdk, version) ->
    configurations.create("robolectricSdk$sdk") {
        isCanBeConsumed = false
        isCanBeResolved = true
        isTransitive = false
        dependencies.add(project.dependencies.create("org.robolectric:android-all-instrumented:$version@jar"))
    }
}
val robolectricSdkDirectory = layout.buildDirectory.dir("robolectric-sdk")
val prepareRobolectricSdks by tasks.registering(Sync::class) {
    from(robolectricSdkConfigurations)
    into(robolectricSdkDirectory)
}
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    dependsOn(prepareRobolectricSdks)
    inputs.files(robolectricSdkConfigurations).withPropertyName("robolectricSdks")
    systemProperty("robolectric.dependency.dir", robolectricSdkDirectory.get().asFile.absolutePath)
    systemProperty("robolectric.offline", "true")
    // Missing jars or another SDK fail the test instead of skipping it or
    // silently falling back to network access. Keep this map in sync on upgrades.
}

// Keep Lifecycle artifacts aligned to an API-36-compatible release.
configurations.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "androidx.lifecycle") {
            useVersion("2.9.4")
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.11.00")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.4")

    // Edit Video: gabung klip, efek, kecepatan, volume (Media3 Transformer).
    implementation("androidx.media3:media3-transformer:1.11.1")
    implementation("androidx.media3:media3-effect:1.11.1")
    implementation("androidx.media3:media3-common:1.11.1")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-ui:1.11.1")

    // Tools → Ambil Audio: encoder MP3 (LAME versi Java murni, LGPL-2.1).
    implementation("de.sciss:jump3r:1.0.5")

    // Upscale foto AI (Real-ESRGAN realesr-general-x4v3, ONNX).
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")

    implementation(platform("io.github.jan-tennert.supabase:bom:3.9.0"))
    implementation("io.github.jan-tennert.supabase:auth-kt")
    implementation("io.ktor:ktor-client-android:3.6.0")

    // Admin Center → Mail (port Tempmail-MCP): IMAP Gmail di perangkat.
    implementation("com.sun.mail:android-mail:1.6.7")
    implementation("com.sun.mail:android-activation:1.6.7")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:core:1.6.1")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.robolectric:robolectric:4.14.1")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
