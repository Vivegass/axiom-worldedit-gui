// Publishes the built jars of the multi-version matrix to CurseForge and Modrinth.
//
// Two modes:
//   Single: ./gradlew publishMods -PmcVersion=26.3
//           uploads ../versions/26.3/build/libs/axiom-worldedit-tools-<mod_version>+mc<mc>.jar
//   Batch:  ./gradlew publishMods
//           uploads every built jar of the matrix from ../versions/<mc>/build/libs/
//           (falls back to ../build/release/ for jars collected by buildAndCollect).
//           Targets without a jar yet are skipped with a warning, so a release can go
//           out while the rest of the matrix still builds.
//
//   ./gradlew publishMods             -> dry run (nothing is uploaded)
//   ./gradlew publishMods -Prelease   -> real upload
//   -Pplatforms=curseforge (or modrinth) limits the upload to one platform.
//   -Pchannel=beta (or alpha) publishes a pre-release instead of a release.
//   A -Prelease run also syncs the Modrinth project body from ../README.md (see modrinthBody
//   below); `syncModrinthDescription -PsyncDescription` re-syncs it without uploading jars.
// Tokens come from the environment only: CURSEFORGE_TOKEN, MODRINTH_TOKEN.
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.Properties

plugins {
    id("me.modmuss50.mod-publish-plugin") version "2.2.1"
}

val modProps = Properties().apply {
    rootDir.resolve("../mod.properties").reader(Charsets.UTF_8).use { load(it) }
}
val modVersion = modProps.getProperty("mod_version")
val defaultMc = modProps.getProperty("minecraft_version")

// Extracts the body of a "## <header>" section from ../CHANGELOG.md.
fun extractChangelog(header: String): String? {
    val lines = rootDir.resolve("../CHANGELOG.md").readLines(Charsets.UTF_8)
    val start = lines.indexOfFirst { it.trim() == header }
    if (start < 0) return null
    val rest = lines.drop(start + 1)
    val end = rest.indexOfFirst { it.startsWith("## ") }.let { if (it < 0) rest.size else it }
    return rest.take(end).joinToString("\n").trim()
}

// Prefers the plain "## 0.4.0" section, falls back to a versioned "## 0.4.0+mc<mc>" one.
fun changelogFor(mc: String): String =
    extractChangelog("## $modVersion")
        ?: extractChangelog("## $modVersion+mc$mc")
        ?: "See CHANGELOG.md"

// ../README.md rewritten for the Modrinth project page: Modrinth resolves relative URLs against
// modrinth.com, so repo-relative links become absolute github.com blob URLs and images become
// raw.githubusercontent.com URLs (both on main). Absolute and in-page links stay untouched.
fun modrinthBody(): String {
    val blobBase = "https://github.com/Vivegass/axiom-worldedit-gui/blob/main"
    val rawBase = "https://raw.githubusercontent.com/Vivegass/axiom-worldedit-gui/main"
    var text = rootDir.resolve("../README.md").readText(Charsets.UTF_8)
    text = Regex("""!\[([^\]]*)]\(([^)\s]+)((?:\s+"[^"]*")?)\)""").replace(text) { m ->
        val url = m.groupValues[2]
        if (url.startsWith("http://") || url.startsWith("https://")) m.value
        else "![${m.groupValues[1]}]($rawBase/$url${m.groupValues[3]})"
    }
    text = Regex("""(?<!!)\[([^\]]+)]\(([^)\s]+)((?:\s+"[^"]*")?)\)""").replace(text) { m ->
        val url = m.groupValues[2]
        if (url.startsWith("http://") || url.startsWith("https://") || url.startsWith("#") || url.startsWith("mailto:")) m.value
        else "[${m.groupValues[1]}]($blobBase/$url${m.groupValues[3]})"
    }
    return text
}

// One entry per built Minecraft version: which MC versions the jar runs on and the Java
// version that build was compiled for (must match the build matrix in ../build.gradle.kts).
data class Target(val id: String, val mcVersions: List<String>, val java: JavaVersion)

val matrix = listOf(
    Target("1.20.1",  listOf("1.20.1"),                       JavaVersion.VERSION_17),
    Target("1.21.1",  listOf("1.21", "1.21.1"),               JavaVersion.VERSION_21),
    Target("1.21.4",  listOf("1.21.4"),                       JavaVersion.VERSION_21),
    Target("1.21.8",  listOf("1.21.6", "1.21.7", "1.21.8"),   JavaVersion.VERSION_21),
    Target("1.21.11", listOf("1.21.9", "1.21.10", "1.21.11"), JavaVersion.VERSION_21),
    Target("26.1",    listOf("26.1"),                         JavaVersion.VERSION_25),
    Target("26.2",    listOf("26.2"),                         JavaVersion.VERSION_25),
    Target("26.3",    listOf("26.3"),                         JavaVersion.VERSION_25),
)

fun jarFor(target: Target): java.io.File? {
    val name = "axiom-worldedit-tools-$modVersion+mc${target.id}.jar"
    for (dir in listOf("../versions/${target.id}/build/libs", "../build/release")) {
        val jar = rootDir.resolve("$dir/$name")
        if (jar.exists()) return jar
    }
    return null
}

// -PmcVersion=<mc> publishes just that one jar, otherwise the whole matrix.
val singleMc = providers.gradleProperty("mcVersion").orNull
val selected = if (singleMc != null) {
    listOf(matrix.firstOrNull { it.id == singleMc }
        ?: throw GradleException("No build matrix entry for MC $singleMc"))
} else {
    matrix
}

val release = providers.gradleProperty("release").isPresent
val syncDescription = providers.gradleProperty("syncDescription").isPresent
val missing = mutableListOf<String>()
val publishTargets = selected.mapNotNull { target ->
    val jar = jarFor(target)
    if (jar == null) missing.add(target.id)
    if (jar == null) null else target to jar
}.toMap()

if (missing.isNotEmpty()) {
    val msg = "No built jar(s) for MC ${missing.joinToString()} " +
        "(expected ../versions/<mc>/build/libs or ../build/release). " +
        "Build first with ../gradlew.bat buildAndCollect."
    if (release || singleMc != null) throw GradleException(msg) else println("WARNING: $msg")
}
if (publishTargets.isEmpty() && !release) {
    println("WARNING: nothing to publish, publishMods will be a no-op (dry run).")
}

val targets = providers.gradleProperty("platforms").getOrElse("curseforge,modrinth").split(",").map { it.trim() }
val channel = providers.gradleProperty("channel").getOrElse("release")

publishMods {
    type = when (channel) {
        "alpha" -> ALPHA
        "beta" -> BETA
        else -> STABLE
    }
    changelog = changelogFor(defaultMc)
    modLoaders.add("fabric")
    // Root-only option in the plugin: every publish task reads it from here.
    dryRun = !release

    val cfOptions = curseforgeOptions {
        projectId = modProps.getProperty("curseforge_project_id", "")
        projectSlug = "axiom-worldedit-tools"
        accessToken = providers.environmentVariable("CURSEFORGE_TOKEN")
        client = true
        server = false
        // CurseForge slugs: the real Axiom is "axiomtool" there ("axiom" is an unrelated mod).
        requires("axiomtool", "worldedit", "fabric-api")
    }
    val mrOptions = modrinthOptions {
        projectId = modProps.getProperty("modrinth_project_id", "")
        accessToken = providers.environmentVariable("MODRINTH_TOKEN")
        requires("axiom", "worldedit", "fabric-api")
        // Despite the name, the plugin sends this as the project *body* (ModifyProject.body)
        // when publishing. Set only for a live (-Prelease) run, so a dry run never touches the
        // live Modrinth page; see modrinthBody() for the README link rewriting.
        if (release) projectDescription.set(modrinthBody())
    }

    publishTargets.forEach { (target, jar) ->
        val fullVersion = "$modVersion+mc${target.id}"
        val display = "Axiom: WorldEdit Tools $modVersion (MC ${target.mcVersions.joinToString(" / ")})"
        val notes = changelogFor(target.id)
        val name = target.id.replace(".", "_")

        if (targets.contains("curseforge")) {
            curseforge("curseforge$name") {
                from(cfOptions)
                file = layout.file(provider { jar })
                version = fullVersion
                displayName = display
                changelog = notes
                minecraftVersions.addAll(target.mcVersions)
                javaVersions.add(target.java)
            }
        }

        if (targets.contains("modrinth")) {
            modrinth("modrinth$name") {
                from(mrOptions)
                file = layout.file(provider { jar })
                version = fullVersion
                displayName = display
                changelog = notes
                minecraftVersions.addAll(target.mcVersions)
            }
        }
    }
}

// Standalone Modrinth body re-sync without uploading jars:
//   ./gradlew syncModrinthDescription -PsyncDescription
// A normal `publishMods -Prelease` already syncs the body via projectDescription above, so
// this task is intentionally not wired into publishMods (no double PATCH).
tasks.register("syncModrinthDescription") {
    description = "PATCHes the Modrinth project body from ../README.md (repo-relative links rewritten to GitHub URLs)"
    group = "publishing"
    onlyIf("live runs only (-Prelease or -PsyncDescription)") { release || syncDescription }
    inputs.file(rootDir.resolve("../README.md"))
    doLast {
        val token = providers.environmentVariable("MODRINTH_TOKEN").orNull
            ?: throw GradleException("MODRINTH_TOKEN is not set")
        val projectId = modProps.getProperty("modrinth_project_id")
        val body = modrinthBody()
        val json = buildString {
            append("{\"body\":\"")
            for (c in body) when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
            }
            append("\"}")
        }
        // HttpClient, not HttpURLConnection: the latter rejects the PATCH method outright.
        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).build()
        val request = HttpRequest.newBuilder(URI("https://api.modrinth.com/v2/project/$projectId"))
            .timeout(Duration.ofSeconds(30))
            .header("Authorization", token)
            .header("Content-Type", "application/json; charset=utf-8")
            .method("PATCH", HttpRequest.BodyPublishers.ofString(json, Charsets.UTF_8))
            .build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() !in 200..299) {
            throw GradleException("Modrinth body sync failed: HTTP ${response.statusCode()} ${response.body()}")
        }
        println("Modrinth project $projectId body synced from README.md (${body.length} chars, HTTP ${response.statusCode()})")
    }
}
