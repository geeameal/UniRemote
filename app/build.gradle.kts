import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
val version = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}
val publicKey = rootProject.file("signing/update-public-key.txt").takeIf { it.isFile }
    ?.readText()?.trim().orEmpty()
require(publicKey.isEmpty() || publicKey.matches(Regex("[A-Za-z0-9+/=]+"))) {
    "Update public key must be a single-line base64 DER public key."
}
val keystorePath = System.getenv("UNIREMOTE_KEYSTORE_PATH")
val devKeystorePath = System.getenv("UNIREMOTE_DEV_KEYSTORE_PATH")
val devKeystorePassword = System.getenv("UNIREMOTE_DEV_KEYSTORE_PASSWORD")
android {
    namespace = "com.geeameal.uniremote"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.geeameal.uniremote"
        minSdk = 26
        targetSdk = 35
        versionCode = version.getProperty("versionCode").toInt()
        versionName = version.getProperty("versionName")
        buildConfigField("String", "UPDATE_KEY", "\"$publicKey\"")
    }
    signingConfigs {
        if (!devKeystorePath.isNullOrBlank()) {
            create("previewPublisher") {
                storeFile = file(devKeystorePath)
                storeType = "PKCS12"
                storePassword = devKeystorePassword
                keyAlias = "uniremote-dev"
                keyPassword = devKeystorePassword
            }
        }
        if (!keystorePath.isNullOrBlank()) {
            create("publisher") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("UNIREMOTE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("UNIREMOTE_KEY_ALIAS")
                keyPassword = System.getenv("UNIREMOTE_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        debug {
            if (!devKeystorePath.isNullOrBlank())
                signingConfig = signingConfigs.getByName("previewPublisher")
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
        }
        release {
            if (!keystorePath.isNullOrBlank()) signingConfig = signingConfigs.getByName("publisher")
            isMinifyEnabled = false
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
tasks.configureEach {
    if (name == "preDebugBuild" && System.getenv("UNIREMOTE_REQUIRE_DEV_SIGNING") == "true") {
        doFirst {
            check(!devKeystorePath.isNullOrBlank() && !devKeystorePassword.isNullOrBlank()) {
                "Permanent development signing must be configured for distributable previews."
            }
        }
    }
    if (name == "preReleaseBuild") {
        doFirst {
            check(publicKey.isNotBlank()) { "Configure signing/update-public-key.txt first." }
            check(!keystorePath.isNullOrBlank()) { "Release keystore must be configured." }
        }
    }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.00"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
