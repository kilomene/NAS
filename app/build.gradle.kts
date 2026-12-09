plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
}

android {
    namespace = "com.novainc.nas"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.novainc.nas"
        minSdk = 26
        targetSdk = 34
        versionCode = 12
        versionName = "2.5"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Registry signing public key (Ed25519, base64 raw) — pinned trust
        // root for the catalogue. The private key never ships.
        // Owner's standing rule (2026-11-28): every value the app needs
        // comes from a GitHub secret at build time. Nothing is baked into
        // the source and nothing is typed into the app by hand. CI fills
        // these from the repo secrets; a missing value stops the build
        // instead of silently baking a default in.
        fun requiredEnv(name: String): String =
            System.getenv(name)?.takeIf { it.isNotBlank() }
                ?: throw GradleException("$name is not set. NAS builds take every value from the repo GitHub secrets.")
        buildConfigField("String", "REGISTRY_PUBKEY_B64", "\"${requiredEnv("NAS_REGISTRY_PUBKEY_B64")}\"")
        buildConfigField("String", "NAS_AGE_IDENTITY", "\"${requiredEnv("NAS_AGE_IDENTITY")}\"")
        buildConfigField("String", "REGISTRY_URL", "\"${requiredEnv("NAS_REGISTRY_URL")}\"")
        buildConfigField("String", "REGISTRY_MIRROR_URL", "\"${requiredEnv("NAS_REGISTRY_MIRROR_URL")}\"")
        buildConfigField("String", "SPEC_URL", "\"${requiredEnv("NAS_SPEC_URL")}\"")
    }

    // Signing: CI/local builds may point NAS_KEYSTORE_FILE /
    // NAS_KEYSTORE_PASSWORD at the permanent Nova keystore so every NAS
    // build carries the same certificate (self-update continuity, spec §13).
    // Without them, the default debug signing is used.
    signingConfigs {
        if (System.getenv("NAS_KEYSTORE_FILE") != null) {
            create("stable") {
                storeFile = file(System.getenv("NAS_KEYSTORE_FILE"))
                storePassword = System.getenv("NAS_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("NAS_KEY_ALIAS") ?: "agt"
                keyPassword = System.getenv("NAS_KEYSTORE_PASSWORD")
                storeType = "PKCS12"
            }
        }
    }
    buildTypes {
        debug {
            if (System.getenv("NAS_KEYSTORE_FILE") != null) {
                signingConfig = signingConfigs.getByName("stable")
            }
        }
        release {
            if (System.getenv("NAS_KEYSTORE_FILE") != null) {
                signingConfig = signingConfigs.getByName("stable")
            }
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.work:work-runtime-ktx:2.9.0")

    // Firebase Cloud Messaging: realtime publish pushes (owner's order
    // 2026-11-28). google-services.json is materialized by CI from the
    // GOOGLE_SERVICES_JSON_B64 repo secret; project agentlink-84609.
    implementation(platform("com.google.firebase:firebase-bom:33.3.0"))
    implementation("com.google.firebase:firebase-messaging")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Real screenshot loading for the app page Preview (Amendment B).
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.google.code.gson:gson:2.10.1")
    // Ed25519 (registry signatures) + X25519/ChaCha20-Poly1305/HKDF (age).
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}
