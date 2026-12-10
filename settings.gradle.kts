pluginManagement {
    includeBuild("build-logic")
    // Loom 1.18 cannot read 26.4's version metadata; newer versions get 1.19, the rest keep the proven 1.18.
    val targetMc = providers.gradleProperty("collins.mc").getOrElse("")
    val loomVersion = providers.gradleProperty("collins.loom").getOrElse(if (targetMc.startsWith("26.4")) "1.19.7" else "1.18.2")
    val modDevVersion = "2.0.147"
    val forgeGradleVersion = "7.0.40"
    resolutionStrategy {
        eachPlugin {
            when (requested.id.id) {
                "net.fabricmc.fabric-loom", "net.fabricmc.fabric-loom-remap" -> useVersion(loomVersion)
                "net.neoforged.moddev" -> useVersion(modDevVersion)
                "net.minecraftforge.gradle" -> useVersion(forgeGradleVersion)
                "net.minecraftforge.jarjar" -> useVersion("0.2.3")
            }
        }
    }
    repositories {
        gradlePluginPortal()
        mavenCentral()
        maven("https://maven.fabricmc.net/")
        // Mirror of maven.neoforged.net, which some networks cannot reach over https.
        maven("https://maven.creeperhost.net/") { content { includeGroupByRegex("net\\.neoforged.*") } }
        maven("https://maven.neoforged.net/releases")
        maven("https://maven.minecraftforge.net/")
    }
}

// ForgeGradle's dev launcher asks for a Java 8 toolchain; let Gradle download one where none is installed.
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        maven("https://repo.papermc.io/repository/maven-public/")
        maven("https://libraries.minecraft.net/")
        maven("https://jitpack.io") {
            content { includeGroup("com.github.TeamNewPipe") }
        }
    }
}

rootProject.name = "collins"

include(":core:domain")
include(":core:protocol")
include(":server:core")
include(":client:core")

// Platform projects pull Minecraft, loaders and server APIs at configuration time.
// `-Pcollins.platforms=paper,fabric` (or `none`) keeps day-to-day builds of the pure modules fast.
val platforms = providers.gradleProperty("collins.platforms").getOrElse("all")
    .split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

fun platformEnabled(name: String) = "all" in platforms || name in platforms

if (platformEnabled("paper")) include(":server:paper")
if (platformEnabled("velocity")) include(":server:velocity")
if (platformEnabled("bungee")) include(":server:bungee")
if (platformEnabled("fabric")) include(":client:fabric")
if (platformEnabled("neoforge")) include(":client:neoforge")
if (platformEnabled("forge")) include(":client:forge")
