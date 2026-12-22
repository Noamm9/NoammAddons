package com.github.noamm9.utils

import com.github.noamm9.NoammAddons.mc
import com.github.noamm9.event.EventBus
import com.github.noamm9.event.impl.*
import com.github.noamm9.event.priority.EventPriority
import com.github.noamm9.init.types.ISelfInit
import net.minecraft.network.protocol.game.ClientboundSetTimePacket
import net.minecraft.network.protocol.ping.ClientboundPongResponsePacket
import net.minecraft.network.protocol.ping.ServerboundPingRequestPacket
import net.minecraft.util.Util
import kotlin.math.min

object ServerUtils: ISelfInit {
    var tps = 20f
    var currentPing = 0L
    var averagePing = 0L

    private var lastTimePacket = 0L
    private var pingStartTime = 0L
    private var isPinging = false
    private var tickCounter = 0

    override fun init() {
        EventBus.register<WorldChangeEvent>(EventPriority.HIGHEST) {
            lastTimePacket = 0L
            isPinging = false
        }

        EventBus.register<TickEvent.Start>(EventPriority.HIGHEST) {
            if (isPinging && Util.getNanos() - pingStartTime > 10_000_000_000L) {
                isPinging = false
            }

            tickCounter ++
            if (tickCounter >= 80) {
                tickCounter = 0
                sendPingRequest()
            }
        }

        EventBus.register<PacketEvent.Received>(EventPriority.HIGHEST) {
            if (event.packet is ClientboundSetTimePacket) {
                val now = System.currentTimeMillis()
                if (lastTimePacket != 0L) {
                    val diff = now - lastTimePacket
                    tps = (20_000f / diff).coerceIn(0f, 20f)
                }
                lastTimePacket = now
            }
            else if (event.packet is ClientboundPongResponsePacket) {
                currentPing = (Util.getMillis() - event.packet.time).coerceAtLeast(0)
                isPinging = false

                val pingLog = mc.debugOverlay.pingLogger
                val sampleSize = min(pingLog.size(), 10)

                if (sampleSize > 0) {
                    var total = 0L
                    for (i in 1 .. sampleSize) total += pingLog.get(pingLog.size() - i)
                    averagePing = total / sampleSize
                }
                else averagePing = currentPing
            }
        }
    }

    private fun sendPingRequest() {
        if (isPinging) return
        val connection = mc.connection ?: return

        isPinging = true
        pingStartTime = Util.getNanos()
        connection.send(ServerboundPingRequestPacket(Util.getMillis()))
    }
}