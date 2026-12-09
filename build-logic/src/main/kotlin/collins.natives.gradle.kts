// Bundles the native media engine into the mod jar under natives/<platform>/ with a SHA-256 manifest that
// NativeLibrary verifies before loading. Release builds pass -Pcollins.nativeDist=<dir> with one folder per
// platform (as produced by CI); without it, the locally built engine is bundled for this machine only.
import java.security.MessageDigest

val nativeRoot = rootProject.layout.projectDirectory.dir("native")
val generated = layout.buildDirectory.dir("generated/natives")
// Relative paths count from the repository root, where CI unpacks the natives.
val distribution = providers.gradleProperty("collins.nativeDist").map { rootProject.file(it) }

fun sha256(file: File): String =
    MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }

fun writePlatform(target: File, files: List<File>) {
    target.mkdirs()
    val manifest = StringBuilder()
    for (file in files) {
        file.copyTo(target.resolve(file.name), overwrite = true)
        manifest.append(sha256(file)).append(' ').append(file.name).appendLine()
    }
    target.resolve("manifest.txt").writeText(manifest.toString())
}

val bundleNatives = tasks.register("bundleNatives") {
    group = "build"
    description = "Copies the native media engine into the mod resources with a checksum manifest."
    inputs.files(nativeRoot.dir("target/release").asFileTree.matching { include("*collins_media.*") })
    if (distribution.isPresent) {
        inputs.dir(distribution)
    } else {
        // cargo writes target/release through a hard link from target/release/deps, which Gradle's file
        // watcher does not notice, so a rebuilt engine would look unchanged. Copying it is cheap.
        outputs.upToDateWhen { false }
    }
    outputs.dir(generated)
    doLast {
        val out = generated.get().asFile.resolve("natives")
        out.deleteRecursively()
        if (distribution.isPresent) {
            val dist = distribution.get()
            dist.listFiles { f -> f.isDirectory }?.forEach { platformDir ->
                val manifest = platformDir.resolve("manifest.txt")
                require(manifest.exists()) { "Missing manifest.txt in $platformDir" }
                val files = manifest.readLines().filter { it.isNotBlank() && !it.startsWith("#") }
                    // sha256sum in binary mode writes "<hash> *<file>".
                    .map { platformDir.resolve(it.trim().split(Regex("\\s+"), 2)[1].removePrefix("*")) }
                writePlatform(out.resolve(platformDir.name), files)
            }
            return@doLast
        }
        val os = System.getProperty("os.name").lowercase()
        val arch = if (System.getProperty("os.arch").lowercase() in setOf("aarch64", "arm64")) "arm64" else "x64"
        val (platform, engineName) = when {
            os.contains("win") -> "windows-$arch" to "collins_media.dll"
            os.contains("mac") -> "macos-$arch" to "libcollins_media.dylib"
            else -> "linux-$arch" to "libcollins_media.so"
        }
        val engine = nativeRoot.file("target/release/$engineName").asFile
        if (!engine.exists()) {
            logger.warn("Native engine not built; the jar will run without playback (cargo build --release in native/)")
            return@doLast
        }
        val files = mutableListOf<File>()
        val ffmpegBin = nativeRoot.dir(".deps/ffmpeg-win64/bin").asFile
        if (os.contains("win") && ffmpegBin.exists()) {
            // Development builds link FFmpeg dynamically; dependencies must load before the engine.
            for (prefix in listOf("avutil", "swresample", "swscale", "avcodec", "avformat")) {
                ffmpegBin.listFiles { f -> f.name.startsWith("$prefix-") && f.name.endsWith(".dll") }?.forEach(files::add)
            }
        }
        files.add(engine)
        writePlatform(out.resolve(platform), files)
    }
}

extensions.configure<SourceSetContainer> {
    named("main") {
        resources.srcDir(generated)
    }
}

tasks.named("processResources") {
    dependsOn(bundleNatives)
}
