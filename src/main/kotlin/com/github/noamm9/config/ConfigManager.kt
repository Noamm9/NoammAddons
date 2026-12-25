package com.github.noamm9.config

import com.github.noamm9.NoammAddons
import com.github.noamm9.features.FeatureManager
import com.github.noamm9.init.types.ISelfInit
import com.github.noamm9.utils.*
import com.github.noamm9.utils.GsonUtils.gsonArray
import com.github.noamm9.utils.GsonUtils.gsonObject
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.ktor.util.GZip
import io.ktor.util.cio.readChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.toByteArray
import kotlinx.coroutines.runBlocking
import net.fabricmc.loader.api.FabricLoader
import java.io.File
import java.util.concurrent.*
import kotlin.io.encoding.Base64

object ConfigManager: ISelfInit {
    private val configRegex = Regex("^[A-Za-z0-9_-]{1,32}$")
    private val configPath = FabricLoader.getInstance().configDir.resolve(NoammAddons.MOD_NAME)
    private val configsDir = configPath.resolve("configs").toFile()
    private val defaultConfigFile = File(configPath.toFile(), "config.json")
    private val selectedConfig = PogObject<String>("currentConfig", "default")
    private var configFile = FileHandler(getConfigs()[selectedConfig.get()] ?: defaultConfigFile)
    private const val VERSION = 1

    val currentConfig get() = selectedConfig.get().takeIf { it in getConfigs() } ?: "default"

    override fun init() {
        ThreadUtils.addShutdownHook(::save)
        ThreadUtils.setTimeout(TimeUnit.MINUTES.toMillis(5)) {
            ThreadUtils.loop(TimeUnit.MINUTES.toMillis(5), block = ::save)
        }
    }

    fun getConfigs(): Map<String, File> {
        val named = configsDir.listFiles()
            ?.filter { it.name.endsWith(".json") && configRegex.matches(it.nameWithoutExtension) }
            ?.associateBy { it.nameWithoutExtension } ?: emptyMap()
        return named + ("default" to defaultConfigFile)
    }

    fun configExists(configName: String) = getConfigs().keys.any { it.equals(configName, true) }

    private fun getNewConfigFile(configName: String): File? {
        val newFile = run {
            if (! configRegex.matches(configName)) return@run null
            val file = File(configsDir, "$configName.json").canonicalFile
            if (file.parentFile != configsDir.canonicalFile) return@run null
            return@run file
        } ?: run {
            ChatUtils.modMessage("&cInvalid config name \"$configName\". Use 1-32 characters: A-Z, 0-9, _ or -.")
            return null
        }

        if (configExists(configName)) {
            ChatUtils.modMessage("&cThere is already a config named \"$configName\".")
            return null
        }

        configsDir.mkdirs()
        return newFile
    }

    fun createConfig(configName: String): Boolean {
        val newFile = getNewConfigFile(configName) ?: return false
        configFile.file.copyTo(newFile)
        configFile = FileHandler(newFile)
        selectedConfig.set(configName)
        ChatUtils.modMessage("&aSuccessfully created config \"$configName\".")
        return true
    }

    fun importConfig(configName: String, content: String): Boolean {
        val newFile = getNewConfigFile(configName) ?: return false
        val config = catch {
            val gzip = ByteReadChannel(Base64.decode(content.trim()))
            val raw = runBlocking { GZip.decode(gzip).toByteArray().decodeToString() }
            raw.takeIf { JsonParser.parseString(it).asJsonObject.get("config").isJsonArray }
        }
        if (config != null) {
            save()
            newFile.writeText(config)
        }

        if (config == null || ! switchConfig(configName, newFile)) {
            newFile.delete()
            ChatUtils.modMessage("&cFailed to import \"$configName\", the data is not a valid config.")
            return false
        }

        ChatUtils.modMessage("&aSuccessfully imported config \"$configName\".")
        return true
    }

    fun exportConfig(configName: String) = runBlocking {
        if (configName == currentConfig) save()
        val configFile = getConfigs()[configName]?.takeIf(File::exists)
        configFile?.readChannel()?.let(GZip::encode)?.toByteArray()
    }?.let(Base64::encode)

    private fun switchConfig(configName: String, file: File): Boolean {
        val previousFile = configFile

        return runCatching {
            configFile = FileHandler(file)
            load()
            selectedConfig.set(configName)
        }.onFailure {
            NoammAddons.logger.error("[ConfigManager] failed to load config \"$configName\"", it)
            configFile = previousFile
            load()
        }.isSuccess
    }

    fun changeConfig(configName: String) {
        if (! configRegex.matches(configName)) return ChatUtils.modMessage("&cInvalid config name \"$configName\".")
        val newConfigFile = getConfigs()[configName] ?: return ChatUtils.modMessage("&cNo config named \"$configName\" was found.")
        if (! newConfigFile.exists()) return ChatUtils.modMessage("&cNo config file found for \"$configName\".")
        if (! switchConfig(configName, newConfigFile)) return ChatUtils.modMessage("&cFailed to load config \"$configName\".")
        ChatUtils.modMessage("&aSuccessfully loaded config \"$configName\".")
    }

    fun deleteConfig(configName: String): Boolean {
        if (configName == "default") {
            ChatUtils.modMessage("&cYou cannot delete the default config.")
            return false
        }

        if (! configRegex.matches(configName)) {
            ChatUtils.modMessage("&cInvalid config name \"$configName\".")
            return false
        }

        val file = getConfigs()[configName] ?: run {
            ChatUtils.modMessage("&cNo config found with the name \"$configName\".")
            return false
        }

        file.delete()
        ChatUtils.modMessage("&aSuccessfully deleted the config \"$configName\".")
        if (configName == selectedConfig.get()) changeConfig("default")
        return true
    }

    fun load() {
        val fileContent = configFile.read().takeUnless(String::isEmpty) ?: return
        val root = JsonParser.parseString(fileContent).asJsonObject
        val originalVersion = root.get("version")?.asInt ?: 0

        val migrated = ConfigMigrator.migrate(root, originalVersion)
        if (migrated.get("version")?.asInt != VERSION) error("[ConfigManager] unsupported config version $originalVersion")

        if (originalVersion != VERSION) {
            configFile.write(GsonUtils.gson.toJson(migrated))
            NoammAddons.logger.info("[ConfigManager] migrated config from version $originalVersion to $VERSION")
        }

        read(migrated)
    }

    fun save() = configFile.write(GsonUtils.gson.toJson(gsonObject {
        addProperty("version", VERSION)
        add("config", gsonArray {
            for (feature in FeatureManager.features) add(gsonObject {
                addProperty("name", feature.jsonName)
                addProperty("enabled", feature.enabled)
                add("configSettings", gsonObject {
                    for (setting in feature.configSettings) {
                        if (setting !is Savable) continue
                        add(setting.jsonName, setting.write())
                    }
                })
            })
        })
        add("hud", gsonArray {
            for (hud in FeatureManager.hudElements) add(gsonObject {
                addProperty("name", hud.name)
                addProperty("x", hud.x)
                addProperty("y", hud.y)
                addProperty("scale", hud.scale)
            })
        })
    }))

    private fun read(root: JsonObject) {
        root.getAsJsonArray("config").map { it.asJsonObject }.forEach { featureElement ->
            val feature = FeatureManager.getFeatureByName(featureElement.get("name")?.asString ?: return@forEach) ?: return@forEach
            if (featureElement.get("enabled")?.asBoolean != feature.enabled) feature.toggle()
            featureElement.getAsJsonObject("configSettings").entrySet().forEach { (name, value) ->
                runCatching { (feature.getSettingByName(name) as? Savable)?.read(value) }.onFailure {
                    NoammAddons.logger.error("Failed to load stored setting for ${feature.name}-$name")
                    throw it
                }
            }
        }

        root.getAsJsonArray("hud")?.forEach { hudElement ->
            val hudObj = hudElement.asJsonObject
            val hud = FeatureManager.getHudByName(hudObj.get("name")?.asString ?: return@forEach) ?: return@forEach
            hudObj.get("x")?.asFloat?.let { hud.x = it }
            hudObj.get("y")?.asFloat?.let { hud.y = it }
            hudObj.get("scale")?.asFloat?.let { hud.scale = it }
        }
    }
}