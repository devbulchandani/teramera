import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// FCM without the google-services plugin (it doesn't support AGP 9 yet):
// read the Firebase config straight into BuildConfig fields.
val firebaseConfig: Map<*, *>? = project.file("google-services.json").takeIf { it.exists() }?.let {
    groovy.json.JsonSlurper().parseText(it.readText()) as Map<*, *>
}
val firebaseProjectInfo = firebaseConfig?.get("project_info") as? Map<*, *>
val firebaseClientInfo = (firebaseConfig?.get("client") as? List<*>)?.firstOrNull()
    ?.let { (it as? Map<*, *>)?.get("client_info") } as? Map<*, *>
val firstApiKey = ((firebaseConfig?.get("client") as? List<*>)?.firstOrNull()
    ?.let { (it as? Map<*, *>)?.get("api_key") } as? List<*>)?.firstOrNull() as? Map<*, *>
val firebaseProjectId = firebaseProjectInfo?.get("project_id")?.toString() ?: ""
val firebaseSenderId = firebaseProjectInfo?.get("project_number")?.toString() ?: ""
val firebaseAppId = firebaseClientInfo?.get("mobilesdk_app_id")?.toString() ?: ""
val firebaseApiKey = firstApiKey?.get("current_key")?.toString() ?: ""

// Release signing: keystore.properties at the repo root locally (gitignored), or
// KEYSTORE_* env vars in CI. Without either, assembleRelease stays unsigned so
// plain `./gradlew assembleDebug` still works on a fresh clone.
val keystoreProps = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
val releaseStorePath = keystoreProps.getProperty("storeFile") ?: System.getenv("KEYSTORE_PATH") ?: ""
val releaseStorePassword = keystoreProps.getProperty("storePassword") ?: System.getenv("KEYSTORE_PASSWORD") ?: ""
val releaseKeyAlias = keystoreProps.getProperty("keyAlias") ?: System.getenv("KEY_ALIAS") ?: ""
val releaseKeyPassword = keystoreProps.getProperty("keyPassword") ?: System.getenv("KEY_PASSWORD") ?: ""
val hasReleaseSigning = releaseStorePath.isNotBlank() &&
    releaseStorePassword.isNotBlank() &&
    rootProject.file(releaseStorePath).exists()

android {
    namespace = "com.example.teramera"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.teramera"
        minSdk = 24
        targetSdk = 37
        versionCode = 41
        versionName = "0.6.21"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Google Sign-In: prefer the user-level ~/.gradle/gradle.properties
        // (survives Android Studio regenerating local.properties), fall back to
        // the repo's local.properties, then to the GOOGLE_WEB_CLIENT_ID env var
        // (set by the release CI workflow).
        val props = Properties().apply {
            listOf(
                File(System.getProperty("user.home"), ".gradle/gradle.properties"),
                rootProject.file("local.properties"),
            ).forEach { f ->
                if (f.exists()) f.inputStream().use { load(it) }
            }
        }
        val webClientId = props.getProperty("google.webClientId", "")
            .ifBlank { System.getenv("GOOGLE_WEB_CLIENT_ID") ?: "" }
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"$webClientId\"")

        buildConfigField("String", "FIREBASE_PROJECT_ID", "\"$firebaseProjectId\"")
        buildConfigField("String", "FIREBASE_SENDER_ID", "\"$firebaseSenderId\"")
        buildConfigField("String", "FIREBASE_APP_ID", "\"$firebaseAppId\"")
        buildConfigField("String", "FIREBASE_API_KEY", "\"$firebaseApiKey\"")
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(releaseStorePath)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                // Store reviewers (Indus Appstore / Phone Play) check the signature
                // schemes, and v3 is the scheme that can carry a key-rotation lineage.
                // v1 is pointless here: minSdk 24 means every device supports v2+.
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            // R8 + resource shrinking. Keep rules live in src/main/keepRules.
            // Verify the signed build on a device after changing these.
            optimization {
                enable = true
            }
            signingConfig = if (hasReleaseSigning) signingConfigs.getByName("release") else null
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.retrofit)
    implementation(libs.retrofit.moshi)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.moshi.kotlin)
    implementation(libs.datastore.preferences)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.playauth)
    implementation(libs.googleid)
    implementation("com.google.firebase:firebase-messaging:24.1.0")
    implementation(libs.coil.compose)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
