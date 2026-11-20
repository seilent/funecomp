import net.seilent.funecomp.logic.SimTokTask
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("funecomp.simtok")
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
    sourceSets.named("main") { kotlin.srcDir(tasks.named<SimTokTask>("simTok").flatMap { it.out }) }
}

dependencies {
    implementation(project(":proto"))
    implementation(project(":state"))
    implementation("net.seilent.funekit:core")
    implementation("net.seilent.funekit:tokens")
    testImplementation(testFixtures(project(":proto")))
    testImplementation(testFixtures("net.seilent.funekit:core"))
    testImplementation(libs.junit)
}

application {
    mainClass.set("net.seilent.funecomp.sim.MainKt")
}

tasks.register<Jar>("simJar") {
    group = "funecomp"
    archiveClassifier.set("all")
    manifest { attributes("Main-Class" to "net.seilent.funecomp.sim.MainKt") }
    from(sourceSets.main.get().output)
    from(configurations.runtimeClasspath.map { cp -> cp.map { if (it.isDirectory) it else zipTree(it) } })
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}
