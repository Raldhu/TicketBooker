import java.net.DatagramSocket
import java.net.InetAddress

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.ticket.booker3d"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.ticket.booker3d"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        // Booking backend: "remote" (the Ktor server in :server) or "fake" (in-process, no server needed).
        // Override with ./gradlew -PbookingBackend=fake or -PbookingBaseUrl=http://10.0.2.2:8080
        val backend = (project.findProperty("bookingBackend") as String?) ?: "remote"
        // Default: this computer's Wi-Fi/LAN address, so a phone on the same network needs no USB.
        // -PbookingBaseUrl=http://127.0.0.1:8080 for USB with `adb reverse tcp:8080 tcp:8080`.
        val baseUrl = (project.findProperty("bookingBaseUrl") as String?) ?: "http://${lanAddress()}:8080"
        buildConfigField("String", "BOOKING_BACKEND", "\"$backend\"")
        buildConfigField("String", "BOOKING_BASE_URL", "\"$baseUrl\"")

        // Firebase login settings, read from app/google-services.json (not committed). Without that
        // file the app still builds and runs, without sign-in (each install gets a random user ID).
        val firebase = firebaseConfig(file("google-services.json"), "com.ticket.booker3d")
        for ((name, value) in firebase) buildConfigField("String", name, "\"$value\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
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
 * The address this computer uses to reach other machines (the interface on the default route).
 * Connecting a UDP socket sends nothing; it only asks the OS which local address it would use.
 */
fun lanAddress(): String = try {
    DatagramSocket().use { socket ->
        socket.connect(InetAddress.getByName("8.8.8.8"), 53)
        socket.localAddress.hostAddress.takeUnless { it == "0.0.0.0" } ?: "127.0.0.1"
    }
} catch (e: Exception) {
    "127.0.0.1"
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
