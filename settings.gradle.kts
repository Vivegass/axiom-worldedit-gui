pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
        maven("https://maven.fabricmc.net/") { name = "Fabric" }
        maven("https://maven.kikugie.dev/releases") { name = "KikuGie Releases" }
    }
}

plugins {
    // Multi-version builds: one src/ tree -> one jar per supported Minecraft version.
    // Latest version: https://stonecutter.kikugie.dev/blog/changes/0.10
    id("dev.kikugie.stonecutter") version "0.10.1"

    // Applies `net.fabricmc.fabric-loom` for the unobfuscated 26.x nodes and
    // `net.fabricmc.fabric-loom-remap` for the obfuscated 1.20.1 - 1.21.11 nodes.
    // https://codeberg.org/KikuGie/loom-back-compat
    id("dev.kikugie.loom-back-compat") version "0.4.3"

    // Auto-provisions missing toolchain JDKs (17 / 21 / 25).
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

stonecutter {
    create(rootProject) {
        versions("1.20.1", "1.21.1", "1.21.4", "1.21.8", "1.21.11", "26.1", "26.2", "26.3")
        vcsVersion = "26.3"
    }
}

rootProject.name = "axiom-worldedit-gui"
