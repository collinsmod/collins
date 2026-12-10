import org.gradle.api.tasks.compile.JavaCompile

plugins {
    id("collins.minecraft-version")
    id("net.fabricmc.fabric-loom-remap") apply false
    id("net.fabricmc.fabric-loom") apply false
}

@Suppress("UNCHECKED_CAST")
val mc = extra["mc"] as Map<String, String>
val obfuscated = mc.getValue("obfuscated").toBoolean()
apply(plugin = if (obfuscated) "net.fabricmc.fabric-loom-remap" else "net.fabricmc.fabric-loom")
apply(plugin = "collins.natives")

// Loom adds project repositories, which makes Gradle ignore the ones from settings.
repositories {
    mavenCentral()
    maven("https://jitpack.io") {
        content { includeGroup("com.github.TeamNewPipe") }
    }
}

// The dev server gets its own folder so its world and settings stay apart from the client's.
extensions.configure<net.fabricmc.loom.api.LoomGradleExtensionAPI> {
    runs.named("server") {
        runDir("run-server/${mc.getValue("minecraft")}")
        programArgs("--nogui")
    }
}

// Dev runs: `-Pcollins.devServer=host:port` joins that server right away.
providers.gradleProperty("collins.devServer").orNull?.let { server ->
    extensions.configure<net.fabricmc.loom.api.LoomGradleExtensionAPI> {
        runs.named("client") { programArgs("--quickPlayMultiplayer", server, "--username", "CollinsDev") }
    }
}

group = providers.gradleProperty("collins.group").get()
version = "${providers.gradleProperty("collins.version").get()}+${mc.getValue("minecraft")}"
extensions.configure<BasePluginExtension> { archivesName = "collins-fabric" }

val javaVersion = mc.getValue("java").toInt()
extensions.configure<JavaPluginExtension> {
    toolchain.languageVersion = JavaLanguageVersion.of(javaVersion)
}
tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = javaVersion
}

// Shared Minecraft code lives in client/mc and is compiled here against Fabric's Minecraft jar.
val mcShared = rootProject.layout.projectDirectory.dir("client/mc/src")
extensions.configure<SourceSetContainer> {
    named("main") {
        java.srcDir(mcShared.dir("main/java"))
        // Every compat.* seam (render, gui, ...) adds its epoch folder, shared and loader-specific.
        // fabric.hooks replaces the loader folder of compat.hooks where Fabric API broke on its own schedule.
        for ((key, seam) in mc.filterKeys { it.startsWith("compat.") }) {
            val loaderSeam = if (key == "compat.hooks") mc["fabric.hooks"] ?: seam else seam
            java.srcDir(mcShared.dir("$seam/java"))
            java.srcDir(layout.projectDirectory.dir("src/$loaderSeam/java"))
            resources.srcDir(layout.projectDirectory.dir("src/$loaderSeam/resources"))
        }
        resources.srcDir(mcShared.dir("main/resources"))
    }
}

val bundled: Configuration = configurations.create("bundled")

dependencies {
    "minecraft"("com.mojang:minecraft:${mc.getValue("minecraft")}")
    if (obfuscated) {
        "mappings"(project.extensions.getByType<net.fabricmc.loom.api.LoomGradleExtensionAPI>().officialMojangMappings())
        "modImplementation"("net.fabricmc:fabric-loader:${mc.getValue("fabric.loader")}")
        "modImplementation"("net.fabricmc.fabric-api:fabric-api:${mc.getValue("fabric.api")}")
    } else {
        "implementation"("net.fabricmc:fabric-loader:${mc.getValue("fabric.loader")}")
        "implementation"("net.fabricmc.fabric-api:fabric-api:${mc.getValue("fabric.api")}")
    }
    "implementation"(project(":client:core"))
    "implementation"(project(":server:core"))
    bundled(project(":client:core"))
    bundled(project(":server:core"))
    // Third-party libraries ship as nested jars so Fabric can deduplicate them with other mods.
    for (library in listOf(
        "com.github.TeamNewPipe:NewPipeExtractor:${libs.versions.newpipe.get()}",
        "com.github.TeamNewPipe:nanojson:e9d656ddb49a412a5a0a5d5ef20ca7ef09549996",
        "org.jsoup:jsoup:1.22.2",
        "org.mozilla:rhino:1.8.1",
        "org.mozilla:rhino-engine:1.8.1",
        "com.google.protobuf:protobuf-javalite:4.35.1",
    )) {
        "include"(library)
    }
}

tasks.named<ProcessResources>("processResources") {
    val props = mapOf(
        "version" to project.version.toString(),
        "minecraftRange" to mc.getValue("fabric.range"),
        "java" to javaVersion.toString(),
        // Only versions without a world render event in Fabric API draw through a mixin (fabric.mixins); the
        // rest name an empty config so fabric.mod.json stays valid JSON before expansion too.
        "mixinConfig" to (mc["fabric.mixins"] ?: "collins.fabric.base.mixins.json"),
    )
    inputs.properties(props)
    filesMatching("fabric.mod.json") { expand(props) }
}

// Collins' own pure-Java modules go into the mod jar; Minecraft already ships Gson, Brigadier and LWJGL.
tasks.named<Jar>("jar") {
    dependsOn(bundled)
    from(bundled.filter { it.name.startsWith("collins-") }.map { zipTree(it) }) {
        exclude("META-INF/MANIFEST.MF")
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}
