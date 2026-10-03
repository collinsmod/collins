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
        java.srcDir(mcShared.dir("${mc.getValue("compat.render")}/java"))
        java.srcDir(layout.projectDirectory.dir("src/${mc.getValue("compat.render")}/java"))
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
}

tasks.named<ProcessResources>("processResources") {
    val props = mapOf(
        "version" to project.version.toString(),
        "minecraftRange" to mc.getValue("fabric.range"),
        "java" to javaVersion.toString(),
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
