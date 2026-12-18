plugins {
    `kotlin-dsl`
}

repositories {
    maven("https://maven.fabricmc.net/")
    mavenCentral()
}

dependencies {
    implementation(libs.fabric.loom)
    implementation(libs.kotlin.gradle.plugin)
    implementation(libs.kotlin.serialization.plugin)
    implementation(libs.shadow.gradle.plugin)

    testImplementation(kotlin("test"))
}

tasks.test { useJUnitPlatform() }