import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Fake booking backend. Run with: ./gradlew :server:run
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

application {
    mainClass.set("com.ticket.booker3d.server.ApplicationKt")
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.server.websockets)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.ktor.server.call.logging)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.logback.classic)
    implementation(libs.sqlite.jdbc)
    implementation(libs.java.jwt) // checks Firebase sign-in tokens
    implementation(libs.jwks.rsa) // fetches Google's public signing keys

    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.ktor.client.content.negotiation)
    testImplementation(libs.ktor.client.websockets)
    testImplementation(libs.kotlin.test.junit)
}

// WebSeatFixtureTest compares this file with the seats Kotlin generates: rerun when it changes.
tasks.test {
    inputs.files(rootProject.file("web/src/venue/__fixtures__/seats.json")).withPathSensitivity(PathSensitivity.RELATIVE)
}

// The server the browser tests run against; see e2e/README.md.
tasks.register<JavaExec>("e2eServer") {
    group = "verification"
    description = "Runs the server for the browser tests in e2e/, which start it themselves."
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.ticket.booker3d.server.E2eServerKt")
    systemProperty("webDir", rootProject.file("e2e/.web").path)
}

// Imports a real stadium from OpenStreetMap: ./scripts/import-osm-stadium.sh --name "Wembley Stadium"
tasks.register<JavaExec>("importOsmStadium") {
    group = "application"
    description = "Imports a stadium's shape from OpenStreetMap into shared/src/main/resources/venues."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.ticket.booker3d.osm.OsmImporterKt")
    workingDir = rootDir
    exitCodeForScripts()
}

// Checks the venue files: ./scripts/check-venues.sh
tasks.register<JavaExec>("checkVenues") {
    group = "verification"
    description = "Checks the venue files in shared/src/main/resources/venues and explains any mistakes."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.ticket.booker3d.venues.CheckVenuesKt")
    workingDir = rootDir
    exitCodeForScripts()
}

/**
 * With -PexitCodeFile=true the program's exit code goes to build/tmp/<task>.exit instead of failing
 * the build, so our scripts can show just the program's own message, without Gradle's error report.
 */
fun JavaExec.exitCodeForScripts() {
    if (!providers.gradleProperty("exitCodeFile").isPresent) return
    val file = layout.buildDirectory.file("tmp/$name.exit")
    isIgnoreExitValue = true
    doLast { file.get().asFile.apply { parentFile.mkdirs() }.writeText((this as JavaExec).executionResult.get().exitValue.toString()) }
}
