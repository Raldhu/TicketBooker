import java.net.DatagramSocket
import java.net.InetAddress

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.example.ticketbooker"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.ticketbooker"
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
