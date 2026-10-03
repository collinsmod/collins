// Exposes the active Minecraft target (versions/<collins.mc>.properties) as the `mc` extra property map.
import java.util.Properties

val mcVersion = providers.gradleProperty("collins.mc").get()
val file = rootProject.layout.projectDirectory.file("versions/$mcVersion.properties").asFile
require(file.exists()) { "No versions/$mcVersion.properties for collins.mc=$mcVersion" }
val props = Properties().apply { file.reader(Charsets.UTF_8).use { load(it) } }
extra["mc"] = props.stringPropertyNames().associateWith { props.getProperty(it).trim() }
