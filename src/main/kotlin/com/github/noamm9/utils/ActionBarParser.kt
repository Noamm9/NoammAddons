package com.github.noamm9.utils

import com.github.noamm9.NoammAddons
import com.github.noamm9.NoammAddons.mc
import com.github.noamm9.event.EventBus.register
import com.github.noamm9.event.impl.MainThreadPacketReceivedEvent
import com.github.noamm9.event.priority.EventPriority
import com.github.noamm9.init.types.ISelfInit
import com.github.noamm9.utils.ChatUtils.formattedText
import com.github.noamm9.utils.dungeons.DungeonListener
import com.github.noamm9.utils.dungeons.map.core.RoomTile
import com.github.noamm9.utils.dungeons.map.handlers.DungeonScanner
import com.github.noamm9.utils.dungeons.map.utils.ScanUtils
import com.github.noamm9.utils.location.LocationUtils
import com.github.noamm9.websocket.WebSocket
import com.github.noamm9.websocket.packets.S2CPacketRoomSecrets
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket
import kotlin.math.roundToInt

object ActionBarParser: ISelfInit {
    val HP_REGEX = Regex("§[c6]([\\d,]+)/([\\d,]+)[\uE010❤]")
    val DEF_REGEX = Regex("""§a([\d,]+)(§a)?[❈]( Defense)?""") // https://regex101.com/r/QDZtRK/1
    val TRUE_DEF_REGEX = Regex("§f(\\d+)\uE027")
    val MANA_REGEX = Regex("§b([\\d,]+)/([\\d,]+)[\uE003✎]( Mana)?")
    val OVERFLOW_REGEX = Regex("§3([\\d,]+)[\uE017ʬ]") // §3100ʬ
    val VITALITY_REGEX = Regex("""§4([\d.,]+)/([\d,.]+)[♨]( Vitality)?""") // https://regex101.com/r/tLHZYG/1
    val STACKS_REGEX = Regex("(?:§6|§6§l)([\\d,]+)([ᝐ⁑҉Ѫ⚶])(?:§r)?")
    val SALVATION_REGEX = Regex("(?:§6|§a§l)?T([12]|3!)(?:§r)?")
    val MANA_USAGE_REGEX = Regex("§b-([\\d,]+) Mana \\(§6.+?§b\\)|§c§lNOT ENOUGH MANA") // §b-50 Mana (§6Speed Boost§b) , §c§lNOT ENOUGH MANA
    val SECRETS_REGEX = Regex("\\s*§7(\\d+)/(\\d+) Secrets") // §76/10 Secrets§r
    val SKILL_XP_REGEX = Regex("\\s*§\\w\\+(?:§\\w)?([\\d,.]+) (?:§\\w)?(\\w+) \\(([^)]+)\\)(?:§r)?") // https://regex101.com/r/HafzCm/2
    val ESSENCE_REGEX = Regex("\\s*§\\w\\+([\\d,]+) (\\w+) Essence(?:§r)?") // https://regex101.com/r/4EEdIl/1

    val currentSpeed get() = ((mc.player?.abilities?.walkingSpeed ?: 0.1f) * 1000).roundToInt()
    var currentHealth = 0
    var maxHealth = 0
    var currentDefense = 0
    var currentTrueDefense = 0
    var currentMana = 0
    var maxMana = 0
    var overflowMana = 0
    var currentVitality = 0
    var maxVitality = 0
    var isVitalityShown = false
    var effectiveHP = 0
    var netherArmorStacks = 0
    var stackSymbol = ""
    var salvation = 0
    var skillXp: String? = null
    var secrets: Int? = 0
    var maxSecrets: Int? = 0

    override fun init() {
        register<MainThreadPacketReceivedEvent.Post>(EventPriority.HIGHEST) {
            if (! LocationUtils.inSkyblock) return@register
            if (event.packet is ClientboundSystemChatPacket && event.packet.overlay()) {
                extractStats(event.packet.content.formattedText)
            }
            else if (event.packet is ClientboundSetActionBarTextPacket) {
                extractStats(event.packet.text.formattedText)
            }
        }
    }

    private fun extractStats(input: String) {
        if (NoammAddons.debugFlags.contains("actionbar")) NoammAddons.logger.info(input)

        HP_REGEX.find(input)?.let { match ->
            currentHealth = match.groupValues[1].remove(",").toIntOrNull() ?: currentHealth
            maxHealth = match.groupValues[2].remove(",").toIntOrNull() ?: maxHealth
        }

        DEF_REGEX.find(input)?.let { match ->
            currentDefense = match.groupValues[1].remove(",").toIntOrNull() ?: currentDefense
        }

        TRUE_DEF_REGEX.find(input)?.let { match ->
            currentTrueDefense = match.groupValues[1].remove(",").toIntOrNull() ?: currentTrueDefense
        }

        effectiveHP = (currentHealth * (1 + currentDefense / 100f)).toInt()

        MANA_REGEX.find(input)?.let { match ->
            currentMana = match.groupValues[1].remove(",").toIntOrNull() ?: currentMana
            maxMana = match.groupValues[2].remove(",").toIntOrNull() ?: maxMana
        }

        OVERFLOW_REGEX.find(input).let { match ->
            overflowMana = match?.groupValues?.get(1)?.remove(",")?.toIntOrNull() ?: 0
        }

        MANA_USAGE_REGEX.find(input)?.let { match ->
            val usage = match.groupValues[1].remove(",").toIntOrNull() ?: 0
            currentMana = (currentMana - usage).coerceAtLeast(0)
        }

        VITALITY_REGEX.find(input)?.let { match ->
            currentVitality = match.groupValues[1].remove(",").toDoubleOrNull()?.toInt() ?: currentVitality
            maxVitality = match.groupValues[2].remove(",").toDoubleOrNull()?.toInt() ?: maxVitality
            isVitalityShown = true
        } ?: ::isVitalityShown.set(false)

        STACKS_REGEX.find(input)?.let { match ->
            netherArmorStacks = match.groupValues[1].remove(",").toIntOrNull() ?: netherArmorStacks
            stackSymbol = match.groupValues[2]
        } ?: ::netherArmorStacks.set(0)

        skillXp = SKILL_XP_REGEX.find(input)?.value?.trim()

        SALVATION_REGEX.find(input)?.let { match ->
            salvation = match.groupValues[1].trimEnd('!').toIntOrNull() ?: salvation
        }

        SECRETS_REGEX.takeIf { LocationUtils.inDungeon }?.find(input)?.let { match ->
            secrets = match.groupValues[1].remove(",").toIntOrNull() ?: secrets
            maxSecrets = match.groupValues[2].remove(",").toIntOrNull() ?: maxSecrets

            ScanUtils.getRoomGraf(mc.player !!.position()).let { (gx, gy) ->
                val roomTile = DungeonScanner.dungeonList[gy * 11 + gx] as? RoomTile ?: return
                if (roomTile.data.name == "Unknown") return

                if (roomTile.uniqueRoom?.foundSecrets != secrets && roomTile.data.secrets == maxSecrets) {
                    roomTile.uniqueRoom?.foundSecrets = secrets !!
                    if (DungeonListener.dungeonTeammatesNoSelf.isNotEmpty()) {
                        WebSocket.send(S2CPacketRoomSecrets(roomTile.data.name, secrets !!))
                    }
                }
            }

            return
        }

        maxSecrets = null
        secrets = null
    }
}