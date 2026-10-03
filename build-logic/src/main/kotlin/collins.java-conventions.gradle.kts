// Shared setup for every pure-Java Collins module: Java 21 bytecode, strict
// compiler warnings and JUnit. Minecraft-facing projects configure their own
// toolchains because 26.x targets Java 25.
plugins {
    `java-library`
}

val catalog = extensions.getByType<VersionCatalogsExtension>().named("libs")

// Projects share short names (`:client:core`, `:server:core`), so the parent path goes into the group to keep
// module coordinates unique; otherwise Gradle treats them as one module.
group = providers.gradleProperty("collins.group").get() + project.path.substringBeforeLast(':').replace(':', '.')
version = providers.gradleProperty("collins.version").get()

java {
    toolchain.languageVersion = JavaLanguageVersion.of(21)
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = 21
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-serial", "-Xlint:-processing", "-Werror"))
}

dependencies {
    testImplementation(platform(catalog.findLibrary("junit-bom").get()))
    testImplementation(catalog.findLibrary("junit-jupiter").get())
    testRuntimeOnly(catalog.findLibrary("junit-launcher").get())
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
