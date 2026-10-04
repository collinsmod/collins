import org.gradle.api.tasks.compile.JavaCompile

plugins {
    java
    id("collins.minecraft-version")
    id("net.minecraftforge.gradle")
    id("net.minecraftforge.jarjar")
    id("collins.natives")
}

@Suppress("UNCHECKED_CAST")
val mc = extra["mc"] as Map<String, String>

// ForgeGradle needs its own repositories on the project, which makes Gradle ignore the ones from settings.
repositories {
    minecraft.mavenizer(this)
    maven(fg.forgeMaven)
    maven(fg.minecraftLibsMaven)
    mavenCentral()
    maven("https://jitpack.io") {
        content { includeGroup("com.github.TeamNewPipe") }
    }
}

group = providers.gradleProperty("collins.group").get()
version = "${providers.gradleProperty("collins.version").get()}+${mc.getValue("minecraft")}"
base { archivesName = "collins-forge" }

val javaVersion = mc.getValue("java").toInt()
java {
    toolchain.languageVersion = JavaLanguageVersion.of(javaVersion)
}
tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = javaVersion
}

// Shared Minecraft code lives in client/mc and is compiled here against Forge's Minecraft jar.
val mcShared = rootProject.layout.projectDirectory.dir("client/mc/src")
sourceSets.main {
    java.srcDir(mcShared.dir("main/java"))
    // Every compat.* seam (render, gui, ...) adds its epoch folder, shared and loader-specific.
    // forge.hooks replaces the loader folder of compat.hooks where Forge broke its API on its own schedule.
    for ((key, seam) in mc.filterKeys { it.startsWith("compat.") }) {
        java.srcDir(mcShared.dir("$seam/java"))
        val loaderSeam = if (key == "compat.hooks") mc["forge.hooks"] ?: seam else seam
        java.srcDir(layout.projectDirectory.dir("src/$loaderSeam/java"))
        resources.srcDir(layout.projectDirectory.dir("src/$loaderSeam/resources"))
    }
    // Forge 56 (1.21.6) moved to EventBus 7, where every event type carries its own BUS.
    java.srcDir(layout.projectDirectory.dir("src/${mc["forge.events"] ?: "ev_1_21_6"}/java"))
    resources.srcDir(mcShared.dir("main/resources"))
}

// 26.x and Forge before 1.21.8 render screens through a mixin (src/h_26_1, src/h_1_21_1). Forge finds mixin configs
// in the jar manifest, and in dev runs through --mixin.config.
val mixinConfig: String? = mc["forge.mixins"]

minecraft {
    mappings("official", mc.getValue("minecraft"))
    runs {
        configureEach {
            workingDir = layout.projectDirectory.dir("run")
            mixinConfig?.let { args("--mixin.config", it) }
        }
        register("client") {
            // `-Pcollins.devServer=host:port` joins that server right away.
            providers.gradleProperty("collins.devServer").orNull?.let { server ->
                args("--quickPlayMultiplayer", server, "--username", "CollinsDev")
            }
        }
        register("server") {
            workingDir = layout.projectDirectory.dir("run-server/${mc.getValue("minecraft")}")
            args("--nogui")
        }
    }
}

// The jarJar task builds the released jar (with nested libraries); the plain jar becomes "slim".
jarJar.register {
    archiveClassifier = null
}
tasks.named<Jar>("jar") {
    archiveClassifier = "slim"
}

// Dev runs default to a Java 8 launcher lookup; point them at the toolchain Minecraft needs.
tasks.withType<JavaExec>().configureEach {
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(mc.getValue("java").toInt()) }
}

val bundled: Configuration = configurations.create("bundled")

dependencies {
    implementation(minecraft.dependency("net.minecraftforge:forge:${mc.getValue("forge")}"))
    implementation(project(":client:core"))
    implementation(project(":server:core"))
    bundled(project(":client:core"))
    bundled(project(":server:core"))
    // Third-party libraries ship as nested jars so Forge can deduplicate them with other mods.
    for ((library, version) in listOf(
        "com.github.TeamNewPipe:NewPipeExtractor" to libs.versions.newpipe.get(),
        "com.github.TeamNewPipe:nanojson" to "e9d656ddb49a412a5a0a5d5ef20ca7ef09549996",
        "org.jsoup:jsoup" to "1.22.2",
        "org.mozilla:rhino" to "1.8.1",
        "org.mozilla:rhino-engine" to "1.8.1",
        "com.google.protobuf:protobuf-javalite" to "4.35.1",
    )) {
        "jarJar"("$library:$version") {
            isTransitive = false
            jarJar.configure(this) { setVersion(version) }
        }
    }
}

tasks.named<ProcessResources>("processResources") {
    val props = mapOf(
        "version" to project.version.toString(),
        "minecraftRange" to mc.getValue("forge.range"),
        // "1.21.8-58.1.22" -> "58": javafml and Forge share the major version.
        "forgeMajor" to mc.getValue("forge").substringAfter('-').substringBefore('.'),
    )
    inputs.properties(props)
    filesMatching("META-INF/mods.toml") { expand(props) }
}

// Collins' own pure-Java modules go into the mod jar; Minecraft already ships Gson, Brigadier and LWJGL.
tasks.withType<Jar>().matching { it.name == "jar" || it.name == "jarJar" }.configureEach {
    dependsOn(bundled)
    from(bundled.filter { it.name.startsWith("collins-") }.map { zipTree(it) }) {
        exclude("META-INF/MANIFEST.MF")
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    mixinConfig?.let { manifest.attributes("MixinConfigs" to it) }
}
