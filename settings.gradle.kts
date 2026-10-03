pluginManagement {
    includeBuild("build-logic")
    val loomVersion = "1.18.2"
    resolutionStrategy {
        eachPlugin {
            when (requested.id.id) {
                "net.fabricmc.fabric-loom", "net.fabricmc.fabric-loom-remap" -> useVersion(loomVersion)
            }
        }
    }
    repositories {
        gradlePluginPortal()
        mavenCentral()
        maven("https://maven.fabricmc.net/")
        maven("https://maven.neoforged.net/releases")
        maven("https://maven.minecraftforge.net/")
    }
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
