plugins {
    kotlin("jvm") version "2.2.21"
    kotlin("plugin.serialization") version "2.2.21"
    application
}

repositories { mavenCentral() }

dependencies {
    implementation("com.fasterxml.jackson.core:jackson-core:2.20.1")
    implementation("com.github.luben:zstd-jni:1.5.7-29")
    implementation("io.ktor:ktor-server-core-jvm:3.3.2")
    implementation("io.ktor:ktor-server-cio-jvm:3.3.2")
    implementation("io.ktor:ktor-server-content-negotiation-jvm:3.3.2")
    implementation("io.ktor:ktor-serialization-kotlinx-json-jvm:3.3.2")
    implementation("ch.qos.logback:logback-classic:1.5.21")
    implementation("org.apache.commons:commons-compress:1.28.0")
}

kotlin { jvmToolchain(17) }
application { mainClass.set("callreceipt.ServerKt") }
