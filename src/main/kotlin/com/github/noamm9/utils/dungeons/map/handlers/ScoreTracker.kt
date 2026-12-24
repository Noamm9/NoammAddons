package com.github.noamm9.utils.dungeons.map.handlers

import com.github.noamm9.NoammAddons.mc
import com.github.noamm9.event.EventBus
import com.github.noamm9.event.impl.*
import com.github.noamm9.features.impl.dungeon.ScoreCalculator
import com.github.noamm9.features.impl.dungeon.map.MapConfig
import com.github.noamm9.init.RemoteFeatures
import com.github.noamm9.init.types.ISelfInit
import com.github.noamm9.utils.*
import com.github.noamm9.utils.ChatUtils.formattedText
import com.github.noamm9.utils.ChatUtils.removeFormatting
import com.github.noamm9.utils.ChatUtils.unformattedText
import com.github.noamm9.utils.dungeons.DungeonListener
import com.github.noamm9.utils.dungeons.map.core.RoomState
import com.github.noamm9.utils.location.LocationUtils
import com.github.noamm9.utils.network.cache.MojangCache
import com.github.noamm9.websocket.WebSocket
import com.github.noamm9.websocket.WebSocketPacket
import com.github.noamm9.websocket.packets.S2CPacketDungeonMimic
import com.github.noamm9.websocket.packets.S2CPacketDungeonPrince
import net.minecraft.network.protocol.game.*
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME
import net.minecraft.world.entity.monster.zombie.Zombie
import kotlin.jvm.optionals.getOrNull
import kotlin.math.*
import kotlin.reflect.KMutableProperty0

object ScoreTracker: ISelfInit {
    private val secretsFoundPattern = Regex(" Secrets Found: §b(?<secrets>\\d+)")
    private val secretsFoundPercentagePattern = Regex(" Secrets Found: §[ae](?<percentage>[\\d.]+)%")
    private val cryptsPattern = Regex(" Crypts: §6(?<crypts>\\d+)")
    private val completedRoomsRegex = Regex(" Completed Rooms: §d(?<count>\\d+)")
    private val dungeonClearedPattern = Regex("Cleared: (?<percentage>\\d+)% \\(\\d+\\)")
    private val timeElapsedPattern = Regex(" Elapsed: (?:(?<hrs>\\d+)h )?(?:(?<min>\\d+)m )?(?:(?<sec>\\d+)s)?")
    private val mimicCharmRegex = Regex("charm you charmed a mimic and captured \\d+ shards from it\\.")
    private val partyChatRegex = Regex("^party > (?:\\[[^]]+] )?(?<name>\\w+): (?<message>.+)$")
    private val maxBats = RemoteFeatures.getFeature("ScoreCalculation")["maxBats"]?.asInt ?: 1

    private var bloodDone = false
    private var secretPercentage = 0.0
    private var clearedPercentage = 0
    private var completedRooms = 0
    private var highestScore = 0
    private val batKillers = mutableSetOf<String>()
    private var secretsScore = 0
    private var clearScore = 0
    private var fullClearScore = 0

    var mimicKilled = false
    var princeKilled = false
    var deathCount = 0
    var foundSecrets = 0
    var cryptsCount = 0
    var secondsElapsed = 0

    val batCount get() = batKillers.size
    val totalRooms get() = floor((completedRooms / (clearedPercentage / 100.0)) + 0.4)
    val totalSecrets get() = (foundSecrets / (secretPercentage / 100.0)).takeUnless(Double::isNaN)?.roundToInt() ?: 0

    val secretsUntil300: Int
        get() {
            if (score >= 300) return 0
            val otherScore = score - secretsScore + run {
                val assume = MapConfig.secretsUntil300Assume
                var gain = 0

                if (assume["Full Clear"]) gain += fullClearScore - clearScore
                if (assume["Crypts"]) gain += 5 - cryptsCount.coerceAtMost(5)
                if (assume["Mimic"] && ! mimicKilled && (LocationUtils.dungeonFloorNumber ?: 0) > 5) gain += 2
                if (assume["Prince"] && ! princeKilled) gain += 1
                if (assume["Bats"]) gain += (maxBats - batCount).coerceIn(0, DungeonListener.dungeonTeammates.size)

                return@run gain
            }

            if (otherScore + 40 < 300) return totalSecrets

            val neededSecrets = run {
                val total = totalSecrets
                val required = requiredSecretPercentage[LocationUtils.dungeonFloor] ?: 1.0
                return@run if (required <= 0.0) total else ceil(total * required).toInt()
            }

            val requiredSecretsScore = (300 - otherScore).coerceAtMost(40)
            val requiredFound = ceil(requiredSecretsScore / 40.0 * neededSecrets).toInt()
            return (requiredFound - foundSecrets).coerceAtLeast(0)
        }

    var score = 0
        private set

    override fun init() {
        EventBus.register<WorldChangeEvent> {
            bloodDone = false
            mimicKilled = false
            princeKilled = false
            batKillers.clear()
            deathCount = 0
            foundSecrets = 0
            cryptsCount = 0
            secretPercentage = .0
            clearedPercentage = 0
            completedRooms = 0
            secondsElapsed = 0
            score = 0
            highestScore = 0
        }

        EventBus.register<DungeonEvent.PlayerDeathEvent> { deathCount ++ }

        EventBus.register<MainThreadPacketReceivedEvent.Post> {
            if (! LocationUtils.inDungeon) return@register
            when (val packet = event.packet) {
                is ClientboundPlayerInfoUpdatePacket -> {
                    if (! packet.actions().containsOneOf(UPDATE_DISPLAY_NAME, ADD_PLAYER)) return@register
                    packet.entries().forEach { entry ->
                        val line = entry.displayName?.formattedText ?: return@forEach

                        when {
                            line.contains("Crypts:") -> cryptsPattern.find(line)?.let {
                                cryptsCount = it.groups["crypts"]?.value?.toIntOrNull() ?: cryptsCount
                            }

                            line.contains("Completed Rooms:") -> completedRoomsRegex.find(line)?.let {
                                completedRooms = it.groups["count"]?.value?.toIntOrNull() ?: completedRooms
                            }

                            line.contains("Secrets Found:") -> if (line.contains('%')) secretsFoundPercentagePattern.find(line)?.let {
                                secretPercentage = it.groups["percentage"]?.value?.toDoubleOrNull() ?: secretPercentage
                            }
                            else secretsFoundPattern.find(line)?.let {
                                foundSecrets = it.groups["secrets"]?.value?.toIntOrNull() ?: foundSecrets
                            }
                        }

                        val oldHighestScore = highestScore
                        recalculate()
                        highestScore = maxOf(highestScore, score)
                        if (highestScore > oldHighestScore) EventBus.post(DungeonEvent.Score(oldHighestScore, highestScore))
                    }
                }

                is ClientboundSetPlayerTeamPacket -> {
                    val prams = packet.parameters.getOrNull() ?: return@register
                    val text = (prams.playerPrefix.string + prams.playerSuffix.string).removeFormatting()

                    when {
                        text.startsWith("Cleared:") -> dungeonClearedPattern.find(text)?.let {
                            val newCompletedRooms = it.groups["percentage"]?.value?.toIntOrNull()
                            if (newCompletedRooms != clearedPercentage && DungeonListener.watcherClearTime != null) bloodDone = true
                            clearedPercentage = newCompletedRooms ?: clearedPercentage
                        }

                        text.startsWith("Time Elapsed:") -> timeElapsedPattern.find(text)?.let { matcher ->
                            val hours = matcher.groups["hrs"]?.value?.toIntOrNull() ?: 0
                            val minutes = matcher.groups["min"]?.value?.toIntOrNull() ?: 0
                            val seconds = matcher.groups["sec"]?.value?.toIntOrNull() ?: 0
                            secondsElapsed = (hours * 3600 + minutes * 60 + seconds)
                        }
                    }
                }

                is ClientboundEntityEventPacket -> {
                    if (packet.eventId.toInt() != 3) return@register
                    if ((LocationUtils.dungeonFloorNumber ?: 0) < 6 || LocationUtils.inBoss) return@register
                    if ((packet.getEntity(mc.level !!) as? Zombie)?.isBaby != true) return@register
                    ::mimicKilled.onKill(S2CPacketDungeonMimic, DungeonEvent.MimicKilled)
                }

                is ClientboundSystemChatPacket -> {
                    if (packet.overlay()) return@register
                    val msg = packet.content.unformattedText.lowercase()
                    val match = partyChatRegex.matchEntire(msg)
                    val isParty = match != null

                    if (! princeKilled) {
                        if (msg == "a prince falls. +1 bonus score") {
                            ::princeKilled.onKill(S2CPacketDungeonPrince, DungeonEvent.PrinceKilled)
                        }
                        else if (isParty && msg.containsOneOf(*princeMessages)) {
                            princeKilled = true
                        }
                    }

                    if (! mimicKilled && (LocationUtils.dungeonFloorNumber ?: 0) > 5 && ! LocationUtils.inBoss) {
                        if (mimicCharmRegex.matches(msg) || msg == "charm you charmed a mimic and captured its shard.") {
                            ::mimicKilled.onKill(S2CPacketDungeonMimic, DungeonEvent.MimicKilled)
                        }
                        else if (isParty && msg.containsOneOf(*mimicMessages)) {
                            mimicKilled = true
                        }
                    }

                    if (msg == "a bat has been slain. +1 bonus score" && registerBatKill(mc.user.profileId.toString().remove("-"))) {
                        if (DungeonListener.dungeonTeammatesNoSelf.isNotEmpty()) WebSocket.send(mapOf("type" to "dungeonbat"))
                        EventBus.post(DungeonEvent.BatKilled)
                    }

                    if (isParty) {
                        if (batKillers.size >= maxBats) return@register
                        val sender = match.groups["name"]?.value ?: return@register
                        val message = match.groups["message"]?.value ?: return@register
                        if (sender.equals(mc.user.name, true)) return@register
                        if (! message.containsOneOf(*batMessages)) return@register
                        val uuid = MojangCache.getOrNull(sender)?.uuid ?: return@register
                        registerBatKill(uuid)
                    }
                }
            }
        }
    }

    fun registerBatKill(uuid: String) = batKillers.size < maxBats && batKillers.add(uuid)

    private fun KMutableProperty0<Boolean>.onKill(packet: WebSocketPacket, event: DungeonEvent) {
        if (get()) return
        set(true)
        if (DungeonListener.dungeonTeammatesNoSelf.isNotEmpty()) WebSocket.send(packet)
        EventBus.post(event)
    }

    private fun recalculate() {
        if (! DungeonListener.dungeonStarted) return
        val currentFloor = LocationUtils.dungeonFloor ?: return
        val currentFloorNumber = LocationUtils.dungeonFloorNumber ?: return

        var bonusScore = cryptsCount.coerceAtMost(5)
        if (mimicKilled && currentFloorNumber > 5) bonusScore += 2
        if (princeKilled) bonusScore += 1
        bonusScore += batKillers.size
        if (ScoreCalculator.isPaul()) bonusScore += 10

        val limit = timeLimit[currentFloor] ?: 100
        val speedScore = if (secondsElapsed <= limit) 100
        else (100 - getSpeedDeduction(((secondsElapsed - limit) * 100f / limit))).toInt().coerceAtLeast(0)

        val effectiveCompletedRooms = completedRooms + (if (! bloodDone) 1 else 0) + (if (! LocationUtils.inBoss) 1 else 0)

        val reqSecret = requiredSecretPercentage[currentFloor] ?: 1.0
        secretsScore = floor((secretPercentage / reqSecret) / 100.0 * 40.0).coerceIn(0.0, 40.0).toInt()

        val completedRoomScore = (effectiveCompletedRooms.toDouble() / totalRooms * 60.0).coerceIn(0.0, 60.0).toInt()
        val skillRooms = floor(effectiveCompletedRooms.toDouble() / totalRooms * 80f).coerceIn(0.0, 80.0).toInt()

        val puzzlePenalty = DungeonListener.puzzles.count { ! it.state.equalsOneOf(RoomState.GREEN, RoomState.CLEARED) } * 10
        val failedPuzzlePenalty = DungeonListener.puzzles.count { it.state == RoomState.FAILED } * 10
        val deathPenalty = (deathCount * 2 - 1).coerceAtLeast(0)

        clearScore = completedRoomScore + (20 + skillRooms - puzzlePenalty - deathPenalty).coerceIn(20, 100)
        fullClearScore = 60 + (100 - failedPuzzlePenalty - deathPenalty).coerceIn(20, 100)
        score = secretsScore + clearScore + bonusScore + speedScore
    }

    private fun getSpeedDeduction(percentage: Float): Float {
        var percentageOver = percentage
        var deduction = 0f

        fun dedu(cap: Float, div: Float) {
            if (percentageOver <= 0) return
            deduction += (percentageOver.coerceAtMost(cap) / div)
            percentageOver -= cap
        }

        dedu(20f, 2f)
        dedu(20f, 3.5f)
        dedu(10f, 4f)
        dedu(10f, 5f)

        if (percentageOver > 0) deduction += (percentageOver / 6f)

        return deduction
    }

    private val requiredSecretPercentage = mapOf(
        "E" to 0.3, "F1" to 0.3, "F2" to 0.4, "F3" to 0.5, "F4" to 0.6,
        "F5" to 0.7, "F6" to 0.85, "F7" to 1.0, "M1" to 1.0, "M2" to 1.0,
        "M3" to 1.0, "M4" to 1.0, "M5" to 1.0, "M6" to 1.0, "M7" to 1.0
    )

    private val timeLimit = mapOf(
        "E" to 600, "F1" to 600, "F2" to 600, "F3" to 600, "F4" to 720,
        "F5" to 600, "F6" to 720, "F7" to 840, "M1" to 480, "M2" to 480,
        "M3" to 480, "M4" to 480, "M5" to 480, "M6" to 600, "M7" to 840
    )

    private val mimicMessages = setOf(
        "mimic dead!", "mimic dead", "mimic killed!", "mimic killed",
        "\$skytils-dungeon-score-mimic$", "child destroyed!", "mimic obliterated!",
        "mimic exorcised!", "mimic destroyed!", "mimic annhilated!",
        "breefing killed", "breefing dead"
    ).toTypedArray()

    private val princeMessages = setOf(
        "prince dead", "prince dead!", "\$skytils-dungeon-score-prince$",
        "prince killed", "prince slain", "prince killed!",
    ).toTypedArray()

    private val batMessages = setOf(
        "bat dead", "bat dead!", "\$skytils-dungeon-score-bat$",
        "bat killed", "bat slain", "bat killed!"
    ).toTypedArray()
}