plugins {
    kotlin("jvm") version "2.4.21"
    kotlin("plugin.serialization") version "2.4.21"
    application
}

group = "com.campusclub"
version = "0.6.0"

repositories {
    mavenCentral()
}

val ktorVersion = "3.6.0"

dependencies {
    implementation("io.ktor:ktor-server-core:$ktorVersion")
    implementation("io.ktor:ktor-server-netty:$ktorVersion")
    implementation("io.ktor:ktor-server-content-negotiation:$ktorVersion")
    implementation("io.ktor:ktor-server-status-pages:$ktorVersion")
    implementation("io.ktor:ktor-serialization-kotlinx-json:$ktorVersion")
    implementation("org.xerial:sqlite-jdbc:3.53.4.0")
    implementation("org.eclipse.angus:jakarta.mail:2.0.5")
    runtimeOnly("org.slf4j:slf4j-simple:2.0.20")

    testImplementation("io.ktor:ktor-server-test-host:$ktorVersion")
    testImplementation(kotlin("test-junit5"))
    testImplementation(platform("org.junit:junit-bom:5.14.4"))
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
    jvmToolchain(21)
}

application {
    // Kotlin places top-level functions from Application.kt in this JVM class.
    mainClass.set("com.campusclub.ApplicationKt")
}

tasks.test {
    useJUnitPlatform()
}

tasks.register<JavaExec>("initAdmin") {
    group = "application"
    description = "Create the local administrator once and save initial credentials locally."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("com.campusclub.admin.InitAdminKt")
}
