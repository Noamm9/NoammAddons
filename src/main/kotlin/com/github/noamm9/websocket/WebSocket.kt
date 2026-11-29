package com.github.noamm9.websocket

import com.github.noamm9.NoammAddons
import com.github.noamm9.NoammAddons.logger
import com.github.noamm9.NoammAddons.mc
import com.github.noamm9.event.EventBus
import com.github.noamm9.event.impl.WebSocketMessageEvent
import com.github.noamm9.init.types.ISelfInit
import com.github.noamm9.utils.*
import com.github.noamm9.utils.network.ApiAuth
import com.github.noamm9.utils.network.WebUtils
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.parameter
import io.ktor.websocket.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.random.Random

internal object WebSocket: ISelfInit {
    private const val LOG_PREFIX = "[${NoammAddons.MOD_NAME}-WebSocket] "
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob() + CoroutineName("${NoammAddons.MOD_NAME}-WebSocket"))
    @Volatile private var session: WebSocketSession? = null

    override fun init() {
        ThreadUtils.addShutdownHook {
            scope.cancel()
            session?.cancel()
            session = null
        }

        scope.launch {
            ApiAuth.tokenFlow.map { it?.let { mc.user.profileId } }.distinctUntilChanged().collectLatest {
                if (it == null) return@collectLatest
                while (true) {
                    connect()
                    delay(Random.nextLong(30_000L, 90_000L))
                }
            }
        }
    }

    fun isConnected() = session?.isActive == true

    fun send(packet: Any) = scope.launch {
        val socket = session?.takeIf(WebSocketSession::isActive) ?: return@launch ChatUtils.debug("ws", "[WS] not connected")
        val json = GsonUtils.gson.toJsonTree(packet).asJsonObject
        val type = PacketRegistry.getType(packet)
        if (type != null) json.addProperty("type", type)
        socket.send(Frame.Text(json.toString()))
        ChatUtils.debug("ws", "[WS] sending $json")
    }

    private suspend fun connect() {
        try {
            val token = ApiAuth.token ?: return logger.info("$LOG_PREFIX no auth token yet, waiting for auth")
            WebUtils.client.webSocket("wss://ws.noamm.org", {
                parameter("name", mc.user.name)
                parameter("token", token)
            }) {
                logger.info("$LOG_PREFIX connected successfully")
                session = this

                for (frame in incoming) if (frame is Frame.Text) mc.submit {
                    EventBus.post(WebSocketMessageEvent(frame.readText()))
                }

                logger.info("$LOG_PREFIX closed: ${closeReason.await()}")
            }
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            logger.info("$LOG_PREFIX error: ${e::class.simpleName}: ${e.message}")
        }
        finally {
            session = null
        }
    }
}