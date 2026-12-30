import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Release signing: keystore.properties in the project root (not committed). See docs/REFERENCE.md, "Release build".
val keystoreFile = rootProject.file("keystore.properties")
val keystore = Properties().apply { if (keystoreFile.exists()) keystoreFile.inputStream().use { load(it) } }

android {
    namespace = "com.ticket.booker3d"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.ticket.booker3d"
        minSdk = 24
        // 36, not 37: Android 17 blocks apps targeting 37 from the local network (where the server is)
        // unless the user grants a permission. Apps targeting 36 can reach it without asking.
        targetSdk = 36
        versionCode = 2
        versionName = "1.1"

        // Booking backend: "remote" (the Ktor server in :server) or "fake" (in-process, no server needed).
        // The app looks for a server on the Wi-Fi first (ServerFinder), then uses the online one.
        val backend = (project.findProperty("bookingBackend") as String?) ?: "remote"
        buildConfigField("String", "BOOKING_BACKEND", "\"$backend\"")
        // -PonlineServer= (empty) builds an app that only looks on the Wi-Fi.
        val onlineServer = (project.findProperty("onlineServer") as String?) ?: "https://ticketbooker-y7uj.onrender.com"
        buildConfigField("String", "ONLINE_SERVER", "\"$onlineServer\"")

        // Firebase login settings, read from app/google-services.json (not committed). Without that
        // file the app still builds and runs, without sign-in (each install gets a random user ID).
        val firebase = firebaseConfig(file("google-services.json"), "com.ticket.booker3d")
        for ((name, value) in firebase) buildConfigField("String", name, "\"$value\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (keystoreFile.exists()) create("release") {
            storeFile = rootProject.file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release") // null: the APK is unsigned and can't be installed
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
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
    implementation(project(":shared"))
    implementation(libs.sceneview)
    implementation(libs.zxing.core) // QR codes on tickets
    implementation(libs.zxing.android.embedded) // camera QR scanning for the gate screen
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.client.websockets)
    implementation(libs.ktor.serialization.kotlinx.json)
    // Login: Firebase Authentication, with Google sign-in through Android's Credential Manager.
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services)
    implementation(libs.googleid)
    implementation(libs.kotlinx.coroutines.play.services)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

/**
 * The Firebase settings the app needs, taken from google-services.json for [packageName].
 * Done here instead of with the google-services Gradle plugin, so the project also builds
 * without the file (then every value is empty and the app runs without sign-in).
 */
fun firebaseConfig(json: File, packageName: String): Map<String, String> {
    val empty = mapOf(
        "FIREBASE_PROJECT_ID" to "", "FIREBASE_APP_ID" to "", "FIREBASE_API_KEY" to "", "FIREBASE_WEB_CLIENT_ID" to "",
    )
    if (!json.exists()) return empty
    @Suppress("UNCHECKED_CAST")
    val root = groovy.json.JsonSlurper().parse(json) as Map<String, Any?>
    val project = root["project_info"] as Map<String, Any?>
    val client = (root["client"] as List<Map<String, Any?>>).firstOrNull {
        ((it["client_info"] as Map<String, Any?>)["android_client_info"] as Map<String, Any?>)["package_name"] == packageName
    } ?: throw GradleException("google-services.json has no app for package $packageName")
    val oauth = (client["oauth_client"] as List<Map<String, Any?>>?).orEmpty()
    return mapOf(
        "FIREBASE_PROJECT_ID" to project["project_id"].toString(),
        "FIREBASE_APP_ID" to (client["client_info"] as Map<String, Any?>)["mobilesdk_app_id"].toString(),
        "FIREBASE_API_KEY" to ((client["api_key"] as List<Map<String, Any?>>).first()["current_key"]).toString(),
        // The "web" client (type 3): Google sign-in issues ID tokens for it, which Firebase accepts.
        "FIREBASE_WEB_CLIENT_ID" to (oauth.firstOrNull { it["client_type"].toString() == "3" }?.get("client_id")?.toString()
            ?: throw GradleException("google-services.json has no web client: enable Google sign-in in Firebase, then download it again")),
    )
}
