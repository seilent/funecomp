import com.android.build.api.artifact.ScopedArtifact
import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.ScopedArtifacts
import org.w3c.dom.Element
import java.net.URLEncoder
import java.util.Properties
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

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
        versionCode = 32
        versionName = "0.4.10"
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

    androidResources {
        noCompress += listOf("otf", "ttf")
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
    debugImplementation("net.seilent.funekit:drive")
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
        check("networkSecurityConfig" !in m && "usesCleartextTraffic" !in m && "ScrobbleCapture" !in m && "UpdateLocal" !in m && "PlayerSite" !in m && "LyricSite" !in m) { "release manifest permits cleartext or names a debug provider" }
        val leaked = classes.asFileTree.filter { it.name.startsWith("ScrobbleCapture") || it.name.startsWith("UpdateLocal") || it.name.startsWith("PlayerSite") || it.name.startsWith("LyricSite") }.map { it.name }
        check(leaked.isEmpty()) { "release classes hold a debug provider: $leaked" }
        val texts = classes.asFileTree.filter { it.name.endsWith(".class") }.map { it.name to it.readText(Charsets.ISO_8859_1) }
        val setters = texts.filter { (n, t) -> n != "Scrobbles.class" && "setCapture" in t }.map { it.first }
        check(setters.isEmpty()) { "release classes set the scrobble capture: $setters" }
        val opens = texts.filter { (_, t) -> "UrlHttp\$Companion" in t && "setOpen" in t }.map { it.first }
        check(opens.isEmpty()) { "release classes set the UrlHttp opener: $opens" }
        val prefs = texts.filter { (_, t) -> "updlocal" in t || "plsite" in t || "lyrsite" in t }.map { it.first }
        check(prefs.isEmpty()) { "release classes read the debug list prefs: $prefs" }
        val seams = texts.filter { (n, t) -> (n == "PlayerSeam.class" || n.startsWith("PlayerSeam$")) && Regex("\\x01\\x00[\\x03-\\xff]set").containsMatchIn(t) }.map { it.first }
        check(seams.isEmpty()) { "release classes set the player seam: $seams" }
    }
}

val checkNoDrive = tasks.register("checkNoDrive")

abstract class DriveCheck : DefaultTask() {
    @get:Input
    abstract val classpath: Property<String>

    @get:Input
    abstract val ids: ListProperty<String>

    @get:Input
    abstract val debugIds: ListProperty<String>

    @get:InputFile
    abstract val manifest: RegularFileProperty

    @TaskAction
    fun run() {
        val bad = mutableListOf<String>()
        val conf = classpath.get()
        val found = ids.get().sorted()
        val debug = debugIds.get().sorted()
        logger.lifecycle("debugRuntimeClasspath: ${debug.joinToString(" ")}")
        logger.lifecycle("$conf: ${found.joinToString(" ")}")
        for (id in listOf(":drive", "net.seilent.funekit:drive")) if (id in found) bad += "$conf has $id"
        val ns = "http://schemas.android.com/apk/res/android"
        val file = manifest.get().asFile
        val tags = setOf("activity", "activity-alias", "service", "receiver", "provider", "meta-data")
        val names = mutableListOf<String>()
        val authorities = mutableListOf<String>()
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(file)
        val all = doc.getElementsByTagName("*")
        for (i in 0 until all.length) {
            val e = all.item(i) as Element
            if (e.tagName in tags) names += e.getAttributeNS(ns, "name")
            authorities += e.getAttributeNS(ns, "authorities").split(';').filter { it.isNotEmpty() }
        }
        logger.lifecycle("$file: components and meta-data ${names.joinToString(" ")}; authorities ${authorities.joinToString(" ")}")
        names.filter { ".drive." in it }.forEach { bad += "$file: name $it" }
        authorities.filter { it == "net.seilent.funecomp.drive" }.forEach { bad += "$file: authority $it" }
        check(":drive" in debug) { "debugRuntimeClasspath has no :drive" }
        check("net.seilent.funecomp.Main" in names) { "$file names no net.seilent.funecomp.Main" }
        check(bad.isEmpty()) { "drive in a non debug build: ${bad.joinToString("; ")}" }
    }
}

abstract class DriveClassCheck : DefaultTask() {
    @get:InputFiles
    abstract val jars: ListProperty<RegularFile>

    @get:InputFiles
    abstract val dirs: ListProperty<Directory>

    @TaskAction
    fun run() {
        val bad = mutableListOf<String>()
        val prefix = "net/seilent/funecomp/drive/"
        val kit = "net/seilent/funekit/drive/"
        val dotted = "net.seilent.funekit.drive."
        val shipped = setOf("SaverPinsKt", "SaverPinnerKt")
        val kept = mutableListOf<String>()
        var classes = 0
        var seam = false
        var host = false
        fun read(at: String, name: String, bytes: ByteArray) {
            classes++
            if (name == "net/seilent/funecomp/DriveSeam.class") seam = true
            if (name == "net/seilent/funekit/screens/host/MusicHost.class") host = true
            if (name.startsWith(prefix)) bad += "$at: $name"
            if (name.startsWith(kit)) {
                kept += name
                if (name.removePrefix(kit).removeSuffix(".class").substringBefore('$') !in shipped) bad += "$at: $name"
            } else {
                val text = String(bytes, Charsets.ISO_8859_1)
                if (kit in text || dotted in text) bad += "$at: $name names the kit drive package"
            }
        }
        for (d in dirs.get()) {
            val root = d.asFile
            root.walkTopDown().filter { it.isFile && it.name.endsWith(".class") }.forEach { f -> read("$root", f.relativeTo(root).invariantSeparatorsPath, f.readBytes()) }
        }
        for (j in jars.get()) {
            ZipFile(j.asFile).use { z ->
                z.entries().asSequence().filter { it.name.endsWith(".class") }.forEach { e -> read("${j.asFile}", e.name, z.getInputStream(e).use { it.readBytes() }) }
            }
        }
        logger.lifecycle("release classes: ${dirs.get().size} dirs, ${jars.get().size} jars, $classes classes; kit drive package ${kept.sorted().joinToString(" ").ifEmpty { "none" }}")
        check(seam) { "release classes hold no net/seilent/funecomp/DriveSeam.class" }
        check(host) { "release classes hold no net/seilent/funekit/screens/host/MusicHost.class" }
        check(bad.isEmpty()) { "drive in a non debug build: ${bad.joinToString("; ")}" }
    }
}

fun componentIds(conf: String) = configurations.named(conf).map { c ->
    c.incoming.resolutionResult.allComponents.mapNotNull { r ->
        when (val id = r.id) {
            is ProjectComponentIdentifier -> id.projectPath
            is ModuleComponentIdentifier -> "${id.group}:${id.module}"
            else -> null
        }
    }
}

androidComponents {
    onVariants { v ->
        val type = v.buildType ?: return@onVariants
        if (type == "debug") return@onVariants
        val variant = v.name.replaceFirstChar { it.uppercase() }
        val conf = "${v.name}RuntimeClasspath"
        val task = tasks.register<DriveCheck>("checkNoDrive$variant") {
            classpath.set(conf)
            ids.set(componentIds(conf))
            debugIds.set(componentIds("debugRuntimeClasspath"))
            manifest.set(v.artifacts.get(SingleArtifact.MERGED_MANIFEST))
        }
        val classes = tasks.register<DriveClassCheck>("checkNoDriveClasses$variant")
        v.artifacts.forScope(ScopedArtifacts.Scope.ALL).use(classes).toGet(ScopedArtifact.CLASSES, DriveClassCheck::jars, DriveClassCheck::dirs)
        checkNoDrive.configure { dependsOn(task, classes) }
        val built = setOf("package$variant", "package${variant}Bundle")
        tasks.matching { t -> t.name in built }.configureEach { dependsOn(task, classes) }
    }
}

tasks.named("check") { dependsOn(checkNoGms, checkNoKeyLeak, checkNoCapture, checkNoDrive) }
