import java.security.MessageDigest

plugins {
    id("collins.java-conventions")
}

base.archivesName = "collins-client-core"

val lwjglNatives = when {
    System.getProperty("os.name").lowercase().contains("win") -> "natives-windows"
    System.getProperty("os.name").lowercase().contains("mac") -> "natives-macos"
    else -> "natives-linux"
}

// Minecraft provides Gson and LWJGL at runtime; the core only compiles against them.
dependencies {
    api(project(":core:protocol"))
    implementation(libs.newpipe)
    compileOnly(libs.gson)
    compileOnly(libs.lwjgl)
    compileOnly(libs.lwjgl.openal)
    testImplementation(libs.gson)
    testImplementation(libs.lwjgl)
    testRuntimeOnly(variantOf(libs.lwjgl) { classifier(lwjglNatives) })
}

/**
 * Collects the locally built engine plus the development FFmpeg libraries into one folder with the same
 * manifest format the mod jar uses, so tests load natives exactly like the game does.
 */
val devNatives = tasks.register("devNatives") {
    val nativeDir = rootProject.layout.projectDirectory.dir("native")
    val output = layout.buildDirectory.dir("dev-natives")
    inputs.files(nativeDir.dir("target/release").asFileTree.matching { include("*collins_media.*") })
    inputs.files(nativeDir.dir(".deps/ffmpeg-win64/bin").asFileTree.matching { include("*.dll") })
    outputs.dir(output)
    doLast {
        val out = output.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        val windows = System.getProperty("os.name").lowercase().contains("win")
        val ffmpegBin = nativeDir.dir(".deps/ffmpeg-win64/bin").asFile
        val engine = nativeDir.file(if (windows) "target/release/collins_media.dll" else "target/release/libcollins_media.so").asFile
        if (!engine.exists()) {
            logger.warn("Native engine not built (cargo build --release in native/); native tests will be skipped")
            return@doLast
        }
        val ordered = mutableListOf<File>()
        if (windows && ffmpegBin.exists()) {
            for (prefix in listOf("avutil", "swresample", "swscale", "avcodec", "avformat")) {
                ffmpegBin.listFiles { f -> f.name.startsWith("$prefix-") && f.name.endsWith(".dll") }?.forEach(ordered::add)
            }
        }
        ordered.add(engine)
        val manifest = StringBuilder()
        for (file in ordered) {
            val target = out.resolve(file.name)
            file.copyTo(target, overwrite = true)
            val digest = MessageDigest.getInstance("SHA-256").digest(target.readBytes()).joinToString("") { "%02x".format(it) }
            manifest.append(digest).append(' ').append(file.name).appendLine()
        }
        out.resolve("manifest.txt").writeText(manifest.toString())
    }
}

tasks.test {
    dependsOn(devNatives)
    systemProperty("collins.native.dir", layout.buildDirectory.dir("dev-natives").get().asFile.absolutePath)
    providers.systemProperty("collins.liveTests").orNull?.let { systemProperty("collins.liveTests", it) }
}
