import org.gradle.api.tasks.compile.JavaCompile

plugins {
    id("collins.minecraft-version")
    id("net.neoforged.moddev")
    id("collins.natives")
}

@Suppress("UNCHECKED_CAST")
val mc = extra["mc"] as Map<String, String>

// ModDevGradle adds project repositories, which makes Gradle ignore the ones from settings.
// The mirror comes first so builds work where maven.neoforged.net is unreachable over https.
repositories {
    maven("https://maven.creeperhost.net/") {
        content { includeGroupByRegex("net\\.neoforged.*") }
    }
    mavenCentral()
    maven("https://libraries.minecraft.net/")
    maven("https://jitpack.io") {
        content { includeGroup("com.github.TeamNewPipe") }
    }
}

group = providers.gradleProperty("collins.group").get()
version = "${providers.gradleProperty("collins.version").get()}+${mc.getValue("minecraft")}"
base { archivesName = "collins-neoforge" }

val javaVersion = mc.getValue("java").toInt()
java {
    toolchain.languageVersion = JavaLanguageVersion.of(javaVersion)
}
tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = javaVersion
}

// Shared Minecraft code lives in client/mc and is compiled here against NeoForge's Minecraft jar.
val mcShared = rootProject.layout.projectDirectory.dir("client/mc/src")
sourceSets.main {
    java.srcDir(mcShared.dir("main/java"))
    // Every compat.* seam (render, gui, ...) adds its epoch folder, shared and loader-specific.
    // neoforge.hooks replaces the loader folder of compat.hooks where NeoForge broke its API on its own schedule.
    for ((key, seam) in mc.filterKeys { it.startsWith("compat.") }) {
        java.srcDir(mcShared.dir("$seam/java"))
        val loaderSeam = if (key == "compat.hooks") mc["neoforge.hooks"] ?: seam else seam
        java.srcDir(layout.projectDirectory.dir("src/$loaderSeam/java"))
    }
    // NeoForge 21.7 split client packet handling into its own event and distributor.
    java.srcDir(layout.projectDirectory.dir("src/${mc["neoforge.network"] ?: "net_1_21_7"}/java"))
    resources.srcDir(mcShared.dir("main/resources"))
}

neoForge {
    version = mc.getValue("neoforge")
    mods {
        register("collins") {
            sourceSet(sourceSets.main.get())
        }
    }
    runs {
        register("client") {
            client()
            // `-Pcollins.devServer=host:port` joins that server right away.
            providers.gradleProperty("collins.devServer").orNull?.let { server ->
                programArguments.addAll("--quickPlayMultiplayer", server, "--username", "CollinsDev")
            }
        }
        register("server") {
            server()
            programArgument("--nogui")
        }
    }
}

val bundled: Configuration = configurations.create("bundled")

dependencies {
    implementation(project(":client:core"))
    implementation(project(":server:core"))
    bundled(project(":client:core"))
    bundled(project(":server:core"))
    // Third-party libraries ship as nested jars so NeoForge can deduplicate them with other mods.
    for (library in listOf(
        "com.github.TeamNewPipe:NewPipeExtractor:${libs.versions.newpipe.get()}",
        "com.github.TeamNewPipe:nanojson:e9d656ddb49a412a5a0a5d5ef20ca7ef09549996",
        "org.jsoup:jsoup:1.22.2",
        "org.mozilla:rhino:1.8.1",
        "org.mozilla:rhino-engine:1.8.1",
        "com.google.protobuf:protobuf-javalite:4.35.1",
    )) {
        jarJar(library)
        // NeoForge 1.21.8 and older only see plain libraries in dev runs when they are listed explicitly.
        if (mc["neoforge.legacyClasspath"] == "true") {
            "additionalRuntimeClasspath"(library)
        }
    }
    if (mc["neoforge.legacyClasspath"] == "true") {
        "additionalRuntimeClasspath"(project(":client:core"))
        "additionalRuntimeClasspath"(project(":server:core"))
    }
}

tasks.named<ProcessResources>("processResources") {
    val props = mapOf(
        "version" to project.version.toString(),
        "minecraftRange" to mc.getValue("neoforge.range"),
        // FML on 26.x renamed logoFile to iconFile and warns about the old key.
        "iconKey" to (mc["neoforge.iconKey"] ?: "logoFile"),
    )
    inputs.properties(props)
    filesMatching("META-INF/neoforge.mods.toml") { expand(props) }
}

// Collins' own pure-Java modules go into the mod jar; Minecraft already ships Gson, Brigadier and LWJGL.
tasks.named<Jar>("jar") {
    dependsOn(bundled)
    from(bundled.filter { it.name.startsWith("collins-") }.map { zipTree(it) }) {
        exclude("META-INF/MANIFEST.MF")
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}
