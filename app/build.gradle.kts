import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("kotlin-kapt")
}

val rootLocalProps: Properties = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.isFile) f.inputStream().use { load(it) }
}

fun configuredValue(name: String): String? =
    providers.gradleProperty(name).orNull
        ?: providers.environmentVariable(name).orNull
        ?: rootLocalProps.getProperty(name)

fun normalizeSupabaseBaseUrl(raw: String?, fallback: String): String {
    val trimmed = raw?.trim()?.trimEnd('/').orEmpty()
    if (trimmed.isEmpty()) return fallback
    return trimmed.removeSuffix("/rest/v1").trimEnd('/')
}

fun buildConfigString(value: String): String = "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""

val releaseStorePath = configuredValue("JARVIS_RELEASE_STORE_FILE")
val releaseStorePassword = configuredValue("JARVIS_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = configuredValue("JARVIS_RELEASE_KEY_ALIAS")
val releaseKeyPassword = configuredValue("JARVIS_RELEASE_KEY_PASSWORD")
val releaseCertSha256 = configuredValue("JARVIS_RELEASE_CERT_SHA256")?.replace(":", "")?.uppercase().orEmpty()
val developerName = configuredValue("JARVIS_DEVELOPER_NAME")?.ifBlank { null } ?: "♪Sukant♪Codes♪"
val copyrightOwner = configuredValue("JARVIS_COPYRIGHT_OWNER")?.ifBlank { null } ?: "Sukant Sir"
val verificationEndpoint = configuredValue("JARVIS_VERIFICATION_ENDPOINT").orEmpty()
// Supabase project "JARVIS-CLOUD_CLI". The URL is public; the publishable (client) key comes from the
// SUPABASE_PUBLISHABLE_KEY Gradle property or environment variable (GitHub Actions secret in CI).
// Never use a service_role / secret key here. If unset, the build still works and auth reports "not configured".
val supabaseUrl = configuredValue("SUPABASE_URL")?.ifBlank { null } ?: "https://yeggjbjcoaaoqntqyjdv.supabase.co"
val supabasePublishableKey = configuredValue("SUPABASE_PUBLISHABLE_KEY")?.trim().orEmpty()
// Dedicated "Jarvis WorkSpace OTA" Supabase backend for initial WorkSpace (ai.jarrvis) discovery.
// Separate from the production JARVIS Supabase project above; never put PATs or service_role keys here.
val workspaceSupabaseUrl = normalizeSupabaseBaseUrl(
    configuredValue("WORKSPACE_SUPABASE_URL"),
    "https://iytmispszoiueaxqbtrg.supabase.co"
)
val workspaceSupabasePublishableKey = configuredValue("WORKSPACE_SUPABASE_PUBLISHABLE_KEY")?.trim().orEmpty()
// Optional. The Web application OAuth client ID that Supabase's Google provider uses (public, not a secret). It enables the in-app
// Google account picker. If unset, the app falls back to the google_web_client_id string resource, and then to browser sign-in.
val googleWebClientId = configuredValue("GOOGLE_WEB_CLIENT_ID")?.trim().orEmpty()
val configuredVersionCode = configuredValue("JARVIS_VERSION_CODE")?.toIntOrNull() ?: 144
val configuredVersionName = configuredValue("JARVIS_VERSION_NAME")?.trim()
    ?.takeIf { it.isNotEmpty() && it.length <= 40 } ?: "1.8.8"
val releaseSigningReady = listOf(releaseStorePath, releaseStorePassword, releaseKeyAlias, releaseKeyPassword).all { !it.isNullOrBlank() }

android {
    namespace = "com.jarvis.assistant"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.jarvis.assistant"
        minSdk = 26
        targetSdk = 34
        versionCode = configuredVersionCode
        versionName = configuredVersionName

        // Phones only. Vosk, JNA and ML Kit each ship native code for four CPU types; x86 / x86_64 (emulators, Chromebooks)
        // are dropped, which roughly halves that native weight. One APK still covers 64-bit and 32-bit ARM phones, so the
        // single-file release and in-app update pipeline is unchanged.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }

        // Only the languages the app itself is translated into (plus English): libraries
        // (Material, Play services, ML Kit...) ship strings for 70+ languages the app never shows.
        resourceConfigurations += listOf("en", "as", "bn", "gu", "hi", "kn", "ml", "mr", "or", "pa", "ta", "te", "ur")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "DEVELOPER_NAME", buildConfigString(developerName.ifBlank { "Unverified developer" }))
        buildConfigField("String", "COPYRIGHT_OWNER", buildConfigString(copyrightOwner.ifBlank { "Unconfigured" }))
        buildConfigField("String", "PINNED_RELEASE_CERT_SHA256", buildConfigString(releaseCertSha256))
        buildConfigField("String", "VERIFICATION_ENDPOINT", buildConfigString(verificationEndpoint))
        buildConfigField("String", "SUPABASE_URL", buildConfigString(supabaseUrl))
        buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", buildConfigString(supabasePublishableKey))
        buildConfigField("String", "WORKSPACE_SUPABASE_URL", buildConfigString(workspaceSupabaseUrl))
        buildConfigField("String", "WORKSPACE_SUPABASE_PUBLISHABLE_KEY", buildConfigString(workspaceSupabasePublishableKey))
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", buildConfigString(googleWebClientId))
        // Public id of the GitHub OAuth app (device flow). Not a secret.
        buildConfigField("String", "GITHUB_OAUTH_CLIENT_ID", buildConfigString(System.getenv("JARVIS_GH_CLIENT_ID").orEmpty()))
    }

    signingConfigs {
        create("release") {
            if (releaseSigningReady) {
                storeFile = file(releaseStorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    packaging {
        // Native libraries are compressed inside the APK: a much smaller download. Android unpacks
        // only this phone's set at install, so 32-bit and 64-bit both stay supported.
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            // BouncyCastle jars (sshj/Public Link) ship identical META-INF files.
            pickFirsts += setOf(
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "META-INF/versions/11/OSGI-INF/MANIFEST.MF"
            )
            excludes += setOf(
                "META-INF/*.SF",
                "META-INF/*.DSA",
                "META-INF/*.RSA",
                "META-INF/INDEX.LIST",
                "META-INF/DEPENDENCIES"
            )
        }
    }

    lint {
        // AndroidX Lifecycle 2.8.6's NullSafeMutableLiveData detector crashes under this project's Kotlin 2.0 UAST.
        // Keep all other lint checks enabled while that upstream detector is incompatible.
        disable += "NullSafeMutableLiveData"
    }
}

tasks.register("verifyReleaseSecurityInputs") {
    doLast {
        check(releaseSigningReady) {
            "Release signing is not configured. Set JARVIS_RELEASE_STORE_FILE, JARVIS_RELEASE_STORE_PASSWORD, JARVIS_RELEASE_KEY_ALIAS, and JARVIS_RELEASE_KEY_PASSWORD in the local environment or Gradle user properties."
        }
        check(releaseCertSha256.matches(Regex("[A-F0-9]{64}"))) {
            "Set JARVIS_RELEASE_CERT_SHA256 to the SHA-256 fingerprint of the release signing certificate."
        }
        check(developerName.isNotBlank() && copyrightOwner.isNotBlank()) {
            "Set JARVIS_DEVELOPER_NAME and JARVIS_COPYRIGHT_OWNER to the verified publisher identity."
        }
    }
}

tasks.matching { it.name == "packageRelease" }.configureEach {
    dependsOn("verifyReleaseSecurityInputs")
}



// sshj (Public Link) needs bcprov-jdk18on; another library drags in the old
// bcprov-jdk15to18 with the same classes, which fails checkReleaseDuplicateClasses.
// Substitute the old modules with the jdk18on ones everywhere.
configurations.configureEach {
    resolutionStrategy.dependencySubstitution {
        substitute(module("org.bouncycastle:bcprov-jdk15to18"))
            .using(module("org.bouncycastle:bcprov-jdk18on:1.78"))
        substitute(module("org.bouncycastle:bcpkix-jdk15to18"))
            .using(module("org.bouncycastle:bcpkix-jdk18on:1.78"))
        substitute(module("org.bouncycastle:bcutil-jdk15to18"))
            .using(module("org.bouncycastle:bcutil-jdk18on:1.78"))
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    // Self-managed Telecom calls over lock screen (Section J, Apache-2.0)
    implementation("androidx.core:core-telecom:1.0.1")
    // Installs the baseline profile on first run so screens open and scroll smooth from the very first launch.
    implementation("androidx.profileinstaller:profileinstaller:1.3.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    // Spring physics for the ChatBox motion language (ChatboxMotion); imported directly, so declared directly.
    implementation("androidx.dynamicanimation:dynamicanimation:1.0.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-livedata-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("androidx.viewpager2:viewpager2:1.1.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("com.airbnb.android:lottie:6.6.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.code.gson:gson:2.10.1")
    implementation("androidx.webkit:webkit:1.12.0")
    // PDF Style Intelligence: reads the rendered PDF (page count, text per page, metadata) so it can be validated; also writes the metadata.
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")
    // The model comes from Google Play services, so it is not inside the APK.
    implementation("com.google.android.gms:play-services-mlkit-face-detection:17.1.0")
    implementation("net.java.dev.jna:jna:5.13.0@aar")
    implementation("com.alphacephei:vosk-android:0.3.75@aar")
    // Native on-device WebRTC VAD; accepts the existing 16 kHz / 20 ms PCM frames.
    implementation("com.github.gkonovalov.android-vad:webrtc:2.0.10")

    // Room Database
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    kapt("androidx.room:room-compiler:2.7.2")

    // Security Crypto for EncryptedSharedPreferences & AndroidX Biometric Authentication
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("androidx.biometric:biometric:1.1.0")
    // In-app Google account picker (Credential Manager) and Google Identity AuthorizationClient.
    implementation("androidx.credentials:credentials:1.2.2")
    implementation("androidx.credentials:credentials-play-services-auth:1.2.2")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.0")
    implementation("com.google.android.gms:play-services-auth:21.4.0")

    // Instant Temporary Public Link: local HTTP server + SSH tunnel (Pinggy).
    // sshj needs the full BouncyCastle provider on Android (see PublicLink.kt).
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("com.hierynomus:sshj:0.38.0")
    implementation("org.bouncycastle:bcprov-jdk18on:1.78")
    // Real scannable QR code generation for WhatsApp-MCP guided pairing (Apache-2.0, pure Java).
    implementation("com.google.zxing:core:3.5.3")
    // Maintained WebRTC Android SDK (Apache-2.0, arm64-v8a + armeabi-v7a) for real VoIP audio calls.
    implementation("io.getstream:stream-webrtc-android:1.3.10")

    testImplementation("junit:junit:4.13.2")
    // Runs Android text classes (Spannable) on the JVM, so the streaming renderer can be checked against the full one.
    testImplementation("org.robolectric:robolectric:4.12.2")
    // Local fake server for the model downloader tests (resume, bad hash, errors).
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    // Real org.json for JVM unit tests (the Android stub throws); used by the task ledger codec tests.
    testImplementation("org.json:json:20231013")
}


