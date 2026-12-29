import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.gradle.api.file.Directory
import org.gradle.api.provider.Provider
import org.gradle.language.jvm.tasks.ProcessResources
import java.io.File
import java.util.*

private fun File.editModJson(edit: MutableMap<String, Any?>.() -> Unit) {
    val modJson = JsonSlurper().parse(this).let { parsed ->
        @Suppress("UNCHECKED_CAST")
        (parsed as Map<String, Any?>).toMutableMap()
    }

    modJson.edit()
    writeText(JsonOutput.prettyPrint(JsonOutput.toJson(modJson)))
}

fun ProcessResources.removeNestedJarMetadata() {
    doLast {
        val modJsonFile = destinationDir.resolve("fabric.mod.json")
        if (modJsonFile.isFile) modJsonFile.editModJson { remove("jars") }
    }
}

fun ProcessResources.writeNestedJarMetadata(includeJarsDir: Provider<Directory>) {
    dependsOn("processIncludeJars")
    inputs.dir(includeJarsDir)

    doLast {
        destinationDir.resolve("fabric.mod.json").editModJson {
            this["jars"] = includeJarsDir.get().asFile.listFiles()
                ?.filter { it.isFile && it.extension == "jar" }
                ?.sortedBy { it.name }
                ?.map { mapOf("file" to "META-INF/jars/${it.name}") }
                .orEmpty()
        }
    }
}

fun ProcessResources.writeBuildInfo() {
    doLast {
        val props = Properties()
        props.setProperty("ci", (System.getenv("GITHUB_ACTIONS") == "true").toString())
        props.setProperty("built_at", System.currentTimeMillis().toString())
        destinationDir.resolve("build-info.properties").outputStream().use { props.store(it, null) }
    }
}