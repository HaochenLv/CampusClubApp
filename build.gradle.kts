plugins {
    kotlin("jvm") version "2.4.21"
    application
}

group = "com.campusclub"
version = "0.1.0"

repositories {
    mavenCentral()
}

val ktorVersion = "3.6.0"

dependencies {
    implementation("io.ktor:ktor-server-core:$ktorVersion")
    implementation("io.ktor:ktor-server-netty:$ktorVersion")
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
