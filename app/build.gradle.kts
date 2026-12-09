import java.net.URLEncoder
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val keystoreProperties = rootProject.file("app/keystores/keystore.properties").takeIf { it.exists() }?.let { f ->
    Properties().apply { f.inputStream().use { load(it) } }
}

val lastFmFile = rootProject.file("app/keystores/lastfm.properties")
val noLastFm = providers.gradleProperty("noLastFm").isPresent
val lastFmHex = Regex("[0-9a-f]{32}")
val lastFm = lastFmFile.takeIf { it.exists() && !noLastFm }?.let { f ->
    Properties().apply { f.inputStream().use { load(it) } }
}

fun lastFmValue(name: String) = "\"" + lastFm?.getProperty(name)?.trim()?.takeIf { lastFmHex.matches(it) }.orEmpty() + "\""

android {
    namespace = "net.seilent.funecomp"
    compileSdk = 36

    defaultConfig {
        applicationId = "net.seilent.funecomp"
        minSdk = 31
        targetSdk = 36
        versionCode = 21
        versionName = "0.4.7"
        buildConfigField("String", "LASTFM_KEY", "\"\"")
        buildConfigField("String", "LASTFM_SECRET", "\"\"")
    }

    signingConfigs {
        create("release") {
            keystoreProperties?.let {
                storeFile = file(it["storeFile"].toString())
                storePassword = it["storePassword"].toString()
                keyAlias = it["keyAlias"].toString()
                keyPassword = it["keyPassword"].toString()
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (keystoreProperties != null) signingConfig = signingConfigs.getByName("release")
            buildConfigField("String", "LASTFM_KEY", lastFmValue("lastfm.key"))
            buildConfigField("String", "LASTFM_SECRET", lastFmValue("lastfm.secret"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += "/assets/org/hipparchus/random/new-joe-kuo-6.21201"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }
}

dependencies {
    implementation(project(":link"))
    implementation(project(":linkapi"))
    implementation(project(":push"))
    implementation(project(":sources"))
    implementation("net.seilent.funekit:core")
    implementation("net.seilent.funekit:artist")
    implementation("net.seilent.funekit:tokens")
    implementation("net.seilent.funekit:kit")
    implementation("net.seilent.funekit:screens")
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.androidx.browser)
}

tasks.named("preBuild") {
    dependsOn(":proto:checkPinSums", ":proto:checkGen")
}

val checkNoGms = tasks.register("checkNoGms") {
    val root = configurations.named("releaseRuntimeClasspath").flatMap { it.incoming.resolutionResult.rootComponent }
    inputs.property("root", root)
    doLast {
        val seen = mutableSetOf<ComponentIdentifier>()
        val bad = mutableListOf<String>()
        val unresolved = mutableListOf<String>()
        fun walk(c: ResolvedComponentResult) {
            if (!seen.add(c.id)) return
            val m = c.id as? ModuleComponentIdentifier
            if (m != null && (m.group.startsWith("com.google.android.gms") || m.group.startsWith("com.google.firebase"))) bad += m.displayName
            for (d in c.dependencies) {
                when (d) {
                    is ResolvedDependencyResult -> walk(d.selected)
                    is UnresolvedDependencyResult -> unresolved += "${d.requested.displayName}: ${d.failure.message}"
                }
            }
        }
        walk(root.get())
        check(unresolved.isEmpty()) { "release classpath has unresolved dependencies: $unresolved" }
        check(bad.isEmpty()) { "release classpath has Google Play Services or Firebase: $bad" }
    }
}

val checkLastFmKey = tasks.register("checkLastFmKey") {
    val file = lastFmFile
    val skip = noLastFm
    val hex = lastFmHex
    doLast {
        if (skip) return@doLast
        check(file.exists()) { "app/keystores/lastfm.properties missing: add lastfm.key and lastfm.secret or pass -PnoLastFm" }
        val p = Properties().apply { file.inputStream().use { load(it) } }
        for (name in listOf("lastfm.key", "lastfm.secret")) {
            check(hex.matches(p.getProperty(name)?.trim().orEmpty())) { "$name in app/keystores/lastfm.properties is not 32 lowercase hex" }
        }
    }
}

tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(checkLastFmKey) }

val checkNoKeyLeak = tasks.register("checkNoKeyLeak") {
    val root = rootProject.projectDir
    val file = lastFmFile
    doLast {
        if (!file.exists()) {
            logger.lifecycle("no key file, scan skipped")
            return@doLast
        }
        val p = Properties().apply { file.inputStream().use { load(it) } }
        val values = listOf("lastfm.key", "lastfm.secret").mapNotNull { p.getProperty(it)?.trim()?.takeIf { v -> v.isNotEmpty() } }
        val needles = values.flatMap { listOf(it, URLEncoder.encode(it, "UTF-8"), it.uppercase(), it.lowercase()) }.distinct()
        fun scanned(rel: List<String>): Boolean {
            if (rel.isEmpty()) return true
            if (rel.any { it in setOf(".git", ".gradle", ".kotlin") }) return false
            if (rel.take(2) == listOf("app", "keystores")) return false
            val b = rel.indexOf("build")
            return b < 0 || b == rel.lastIndex || rel[b + 1] in setOf("test-results", "reports")
        }
        val hits = root.walkTopDown()
            .onEnter { scanned(it.relativeTo(root).invariantSeparatorsPath.split('/').filter { s -> s.isNotEmpty() }) }
            .filter { it.isFile }
            .filter { f ->
                val rel = f.relativeTo(root).invariantSeparatorsPath.split('/')
                val b = rel.indexOf("build")
                b < 0 || b < rel.lastIndex - 1
            }
            .filter { f ->
                val text = String(f.readBytes(), Charsets.ISO_8859_1)
                needles.any { text.contains(it) }
            }
            .map { it.relativeTo(root).invariantSeparatorsPath }
            .toList()
        check(hits.isEmpty()) { "Last.fm key or secret found in: ${hits.joinToString(", ")}" }
        logger.lifecycle("no key leak in ${root.name}")
    }
}

val checkNoCapture = tasks.register("checkNoCapture") {
    val manifests = files(tasks.named("processReleaseMainManifest"))
    val classes = files(tasks.named("compileReleaseKotlin"))
    inputs.files(manifests, classes)
    doLast {
        val m = manifests.asFileTree.filter { it.name == "AndroidManifest.xml" }.joinToString("\n") { it.readText() }
        check(m.isNotEmpty()) { "no merged release manifest" }
        check("networkSecurityConfig" !in m && "usesCleartextTraffic" !in m && "ScrobbleCapture" !in m && "UpdateLocal" !in m && "PlayerSite" !in m) { "release manifest permits cleartext or names a debug provider" }
        val leaked = classes.asFileTree.filter { it.name.startsWith("ScrobbleCapture") || it.name.startsWith("UpdateLocal") || it.name.startsWith("PlayerSite") }.map { it.name }
        check(leaked.isEmpty()) { "release classes hold a debug provider: $leaked" }
        val texts = classes.asFileTree.filter { it.name.endsWith(".class") }.map { it.name to it.readText(Charsets.ISO_8859_1) }
        val setters = texts.filter { (n, t) -> n != "Scrobbles.class" && "setCapture" in t }.map { it.first }
        check(setters.isEmpty()) { "release classes set the scrobble capture: $setters" }
        val prefs = texts.filter { (_, t) -> "updlocal" in t || "plsite" in t }.map { it.first }
        check(prefs.isEmpty()) { "release classes read the debug list prefs: $prefs" }
        val seams = texts.filter { (n, t) -> (n == "PlayerSeam.class" || n.startsWith("PlayerSeam$")) && Regex("\\x01\\x00[\\x03-\\xff]set").containsMatchIn(t) }.map { it.first }
        check(seams.isEmpty()) { "release classes set the player seam: $seams" }
    }
}

tasks.named("check") { dependsOn(checkNoGms, checkNoKeyLeak, checkNoCapture) }
