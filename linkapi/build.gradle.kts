import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
}

dependencies {
    api(project(":link"))
    api("net.seilent.funekit:api")
    implementation("net.seilent.funekit:artist")
    implementation("net.seilent.funekit:core")
    implementation("net.seilent.funekit:tokens")
}
