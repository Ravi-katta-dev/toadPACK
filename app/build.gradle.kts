plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.dukeoftoad.toadpack"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "com.dukeoftoad.toadpack"
        minSdk = 29
        targetSdk = 37
        // Keep new release-workflow codes above the former unified workflow's 100+run-number range.
        versionCode = 100_000 + (System.getenv("GITHUB_RUN_NUMBER")?.toInt() ?: 0)
        versionName = "0.10.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    val keystore = System.getenv("KEYSTORE_FILE")
    val storePasswordValue = System.getenv("KEYSTORE_PASSWORD")
    val keyAliasValue = System.getenv("KEY_ALIAS")
    val keyPasswordValue = System.getenv("KEY_PASSWORD")
    val releaseSigningConfigured = !keystore.isNullOrBlank() &&
        !storePasswordValue.isNullOrBlank() && !keyAliasValue.isNullOrBlank() &&
        !keyPasswordValue.isNullOrBlank()
    if (releaseSigningConfigured) {
        signingConfigs.create("release") {
            storeFile = file(keystore!!)
            storePassword = storePasswordValue
            keyAlias = keyAliasValue
            keyPassword = keyPasswordValue
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            if (releaseSigningConfigured) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.fragment:fragment-ktx:1.8.9")
    implementation("org.maplibre.gl:android-sdk:11.7.0")
        implementation("org.kiwix:libkiwix:2.7.0")
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.21.0")
    implementation("com.google.android.gms:play-services-nearby:19.5.1")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("com.google.zxing:core:3.5.3")

    testImplementation("junit:junit:4.13.2")
}
