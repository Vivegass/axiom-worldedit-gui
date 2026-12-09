// Shared node build script: Stonecutter evaluates it once per registered version
// (see settings.gradle.kts). `sc.current.version` is the Minecraft version of the node.
plugins {
    // Applies `net.fabricmc.fabric-loom` (no remapping, unobfuscated 26.x) or
    // `net.fabricmc.fabric-loom-remap` (intermediary, 1.20.1-1.21.11) depending on the node.
    id("dev.kikugie.loom-back-compat")
}

// Output: axiom-worldedit-tools-<mod_version>+mc<mc_version>.jar
version = "${sc.properties["mod.version"]}+mc${sc.current.version}"
base.archivesName = sc.properties["mod.artifact"]

val requiredJava: JavaVersion = when {
    sc.current.parsed >= "26.1" -> JavaVersion.VERSION_25
    sc.current.parsed >= "1.20.5" -> JavaVersion.VERSION_21
    else -> JavaVersion.VERSION_17
}

// Closed-distribution jars are never bundled (GPL-3.0 compliance: no shaded
// third-party classes in the output jar), they only feed the compile classpath.
val axiomJar = rootProject.file("libs/${sc.current.version}/${sc.properties["deps.axiom_file"]}")
val worldeditJar = rootProject.file("libs/${sc.current.version}/${sc.properties["deps.worldedit_file"]}")

tasks.register("checkLocalDeps") {
    group = "build"
    description = "Verifies the local closed-distribution jars exist."
    val jars = files(axiomJar, worldeditJar)
    doLast {
        for (jar in jars.files) {
            if (!jar.exists()) {
                throw GradleException(
                    "Local mod jar not found: $jar. Copy the official build for MC " +
                        "${sc.current.version} into libs/${sc.current.version}/ " +
                        "(see docs/MULTIVERSION_PLAN.md section 1.4)."
                )
            }
        }
    }
}

dependencies {
    minecraft("com.mojang:minecraft:${sc.current.version}")
    // Mojang mappings on the obfuscated nodes; a no-op on the unobfuscated 26.x nodes.
    loomx.applyMojangMappings()

    modImplementation("net.fabricmc:fabric-loader:${sc.properties["deps.fabric_loader"]}")
    // The addon itself does not call Fabric API, but the Axiom/WorldEdit classes it
    // compiles against implement its interfaces, so keep it on the compile classpath.
    modImplementation("net.fabricmc.fabric-api:fabric-api:${sc.properties["deps.fabric_api"]}")

    if (sc.current.parsed > "26") {
        // 26.x: Axiom and vanilla are unobfuscated, no remapping involved.
        compileOnly(files(axiomJar))
        compileOnly(files(worldeditJar))
        // Axiom's public client API ships inside the Axiom jar; some Axiom classes we
        // use refer to it. Extract the nested jar onto the compile classpath.
        compileOnly(fileTree("$buildDir/axiomDeps") {
            include("META-INF/jars/axiomclientapi*.jar")
        }.builtBy("extractAxiomNestedJars"))
    } else {
        // 1.20.1-1.21.11: modCompileOnly makes Loom remap the intermediary-mapped Axiom and
        // WorldEdit jars (class_* types in their signatures) to Mojang mappings for
        // compilation, and the vanilla-targeting mixins get their names baked in for the
        // intermediary runtime.
        modCompileOnly(files(axiomJar))
        modCompileOnly(files(worldeditJar))
        // Loom does not put the nested public client API of the Axiom jar on the compile
        // classpath by itself (BooleanRegion/BlockRegion/TriIntConsumer stay unreachable), so
        // the nested jar is extracted per node and remapped through its own modCompileOnly.
        modCompileOnly(fileTree("$buildDir/axiomDeps") {
            include("META-INF/jars/axiomclientapi*.jar")
        }.builtBy("extractAxiomNestedJars"))
    }
}

// Unobfuscated and remap nodes alike: unzip the nested public client API from the local Axiom jar.
tasks.register<Copy>("extractAxiomNestedJars") {
    description = "Extracts the nested axiomclientapi jar from the local Axiom jar."
    from(zipTree(axiomJar)) {
        include("META-INF/jars/axiomclientapi*.jar")
    }
    into(layout.buildDirectory.dir("axiomDeps"))
}

loom {
    fabricModJsonPath = rootProject.file("src/main/resources/fabric.mod.json")
}

repositories {
    mavenCentral()
}

java {
    sourceCompatibility = requiredJava
    targetCompatibility = requiredJava
    toolchain {
        languageVersion = JavaLanguageVersion.of(requiredJava.majorVersion)
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

tasks {
    processResources {
        // Expands every placeholder fabric.mod.json and both mixin configs use.
        val fabricProps = mapOf(
            "version" to "${sc.properties["mod.version"]}+mc${sc.current.version}",
            "author" to sc.properties["mod.author"],
            "homepage" to sc.properties["mod.homepage"],
            "sources" to sc.properties["mod.sources"],
            "issues" to sc.properties["mod.issues"],
            "minecraft_dependency" to sc.properties["mod.mc_compat"],
            "axiom_dependency" to sc.properties["deps.axiom"],
            "worldedit_dependency" to sc.properties["deps.worldedit"],
            "java_version" to requiredJava.majorVersion.toString(),
        )
        inputs.properties(fabricProps)

        filesMatching("fabric.mod.json") { expand(fabricProps) }
        filesMatching("axiom_worldedit_gui.mixins.json") {
            expand("java_version" to requiredJava.majorVersion.toString())
        }
        filesMatching("axiom_worldedit_gui.compat.mixins.json") {
            expand("java_version" to requiredJava.majorVersion.toString())
        }
    }

    jar {
        from(rootProject.file("LICENSE")) {
            rename { "LICENSE_axiom_worldedit_gui" }
        }
    }

    named("compileJava") { dependsOn("checkLocalDeps", "extractAxiomNestedJars") }

    // Builds the node and copies its jar into the shared build/release folder.
    // `./gradlew buildAndCollect` therefore builds all eight versions.
    if (project.parent != null) {
        register<Copy>("buildAndCollect") {
            group = "build"
            description = "Builds the mod jar for ${sc.current.version} and copies it to build/release"
            dependsOn("build")
            from(loomx.modJar.flatMap { it.archiveFile })
            into(rootProject.layout.buildDirectory.dir("release"))
        }
    }
}
