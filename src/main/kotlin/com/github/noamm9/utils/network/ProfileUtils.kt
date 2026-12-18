package com.github.noamm9.utils.network

import com.github.noamm9.NoammAddons
import com.github.noamm9.NoammAddons.mc
import com.github.noamm9.event.EventBus
import com.github.noamm9.event.impl.ChatMessageEvent
import com.github.noamm9.utils.*
import com.github.noamm9.utils.dungeons.DungeonListener
import com.github.noamm9.utils.location.LocationUtils
import com.github.noamm9.utils.network.cache.*
import com.github.noamm9.utils.network.data.DungeonStats
import com.github.noamm9.utils.network.data.MojangData
import com.github.noamm9.websocket.WebSocket
import io.ktor.client.call.body
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.delay
import java.io.IOException
import java.util.concurrent.*

internal object ProfileUtils {
    private const val mojang = "https://api.minecraftservices.com/minecraft/profile/lookup/name"

    suspend fun getUUIDbyName(name: String): Result<MojangData> {
        val key = name.lowercase()
        MojangCache.check(key)?.let { return it }

        val result = WebUtils.get("$mojang/$key").mapCatching { response ->
            if (response.status.value == 429) throw RateLimitedException(name)
            if (! response.status.isSuccess() || response.status.value == 204) {
                val body = catch { response.bodyAsText() }.orEmpty()
                throw IOException("$name not found, HTTP ${response.status.value}: ${body.take(100)}")
            }
            val mojangData = response.body<MojangData>()
            MojangCache.addToCache(mojangData)
            return@mapCatching mojangData
        }

        if (result.isSuccess) return result

        result.exceptionOrNull()?.let {
            NoammAddons.logger.error("[${this.javaClass.simpleName}] getUUIDbyName($name) failed: ${it.message}", it)
        }

        if (result.exceptionOrNull() is RateLimitedException) {
            MojangCache.addFailedToCache(key, TimeUnit.MINUTES.toMillis(5))
        }
        else MojangCache.addFailedToCache(key)

        return result
    }

    suspend fun getSecrets(playerName: String): Result<Long> {
        val name = playerName.lowercase()
        if (name == mc.user.name.lowercase() && DungeonListener.thePlayer?.isDead == false) {
            return getSecretsCMD()
        }

        SecretCache.check(name)?.let { return it }

        return getUUIDbyName(name).mapCatching { mojangData ->
            NoammAPI.getSecrets(mojangData.uuid).getOrThrow()
        }.apply {
            onSuccess { SecretCache.addToCache(name, it) }
            onFailure { error ->
                if (error is NoammAPI.NoammAPIException || error is RateLimitedException) return@onFailure
                SecretCache.addFailedToCache(name)
            }
        }
    }

    suspend fun getProfile(playerName: String): Result<DungeonStats> {
        val name = playerName.lowercase()
        ProfileCache.check(name)?.let { return it }

        return getUUIDbyName(name).mapCatching { mojangData ->
            NoammAPI.getDungeonStats(mojangData.uuid).getOrThrow()
        }.apply {
            onSuccess { ProfileCache.addToCache(name, it) }
            onFailure { error ->
                if (error is NoammAPI.NoammAPIException || error is RateLimitedException) return@onFailure
                ProfileCache.addFailedToCache(name)
            }
        }
    }

    // usually I don't like running commands in the background
    // but this one seems to behave exactly like /locraw.
    // meaning it does not affect the message spam cooldown
    suspend fun getSecretsCMD(): Result<Long> {
        if (! LocationUtils.inSkyblock) return Result.failure(Exception("Not in Skyblock"))
        _totalSecrets = null
        chatListener.register()
        ChatUtils.sendCommand("/secretcount")
        ThreadUtils.setTimeout(5000) { chatListener.unregister() }
        while (chatListener.isActive) delay(50)
        val secrets = _totalSecrets ?: return Result.failure(Exception("Secrets count command timed out"))
        SecretCache.addToCache(mc.user.name.lowercase(), secrets)
        return Result.success(secrets)
    }

    private val regex = Regex("^\\w+: \\d+$")
    private var _totalSecrets: Long? = null
    private val chatListener = EventBus.listener<ChatMessageEvent> {
        if (event.unformattedText == "Secret Counts:") return@listener event.cancel()
        if (! event.unformattedText.matches(regex)) return@listener
        event.isCanceled = true

        if (event.unformattedText.substringBefore(":") != mc.user.name) return@listener
        _totalSecrets = event.unformattedText.substringAfter(": ").toLongOrNull()
        WebSocket.send(mapOf("type" to "secretcount", "secrets" to _totalSecrets))
        ThreadUtils.scheduledTaskServer(5) { listener.unregister() }
    }

    class RateLimitedException(name: String): IOException("Rate limited while looking up $name")
}