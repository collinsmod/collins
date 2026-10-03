plugins {
    id("collins.java-conventions")
}

base.archivesName = "collins-paper"

dependencies {
    implementation(project(":server:core"))
    compileOnly(libs.paper.api)
}

// Paper ships Gson, Brigadier and Adventure, so the plugin jar only bundles Collins' own modules.
tasks.jar {
    val bundled = configurations.runtimeClasspath.get().filter { it.name.startsWith("collins-") }
    dependsOn(configurations.runtimeClasspath)
    from(bundled.map { zipTree(it) }) {
        exclude("META-INF/MANIFEST.MF")
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

tasks.processResources {
    val version = project.version.toString()
    inputs.property("version", version)
    filesMatching("plugin.yml") {
        expand("version" to version)
    }
}
