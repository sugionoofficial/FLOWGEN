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

// Release signing: keystore.properties at the repo root (CI writes it from
// repository secrets when available) or the committed .github/signing files.
val releaseSigningProps = Properties().apply {
    val candidates = listOf(
        rootProject.file("keystore.properties"),
        rootProject.file(".github/signing/keystore.properties")
    )
    val propsFile = candidates.firstOrNull { it.exists() }
    if (propsFile != null) propsFile.inputStream().use { load(it) }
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
        versionCode = 170
        versionName = "0.5.57"
        // Hanya ABI ARM (HP) agar APK tidak membengkak oleh library ONNX Runtime.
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
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.findByName("release")
                ?: signingConfigs.getByName("debug")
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

// Robolectric resolves Android runtime jars itself, outside Gradle's repository
// configuration. Use Maven Central's canonical HTTPS endpoint for those test-only
// downloads as well; do not skip the Android tests on a resolver/network failure.
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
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
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.robolectric:robolectric:4.14.1")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
