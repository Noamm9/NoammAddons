package com.github.noamm9.features.impl.floor7.devices

//#if CHEAT

import com.github.noamm9.NoammAddons
import com.github.noamm9.config.types.*
import com.github.noamm9.event.impl.*
import com.github.noamm9.features.Feature
import com.github.noamm9.features.impl.floor7.MelodyDisplay
import com.github.noamm9.ui.utils.Animation.Companion.easeInOutCubic
import com.github.noamm9.utils.*
import com.github.noamm9.utils.ActionUtils.queue
import com.github.noamm9.utils.ActionUtils.waitTicks
import com.github.noamm9.utils.MathUtils.calcYawPitch
import com.github.noamm9.utils.MathUtils.center
import com.github.noamm9.utils.MathUtils.interpolateYaw
import com.github.noamm9.utils.MathUtils.lerp
import com.github.noamm9.utils.PlayerUtils.leapAction
import com.github.noamm9.utils.PlayerUtils.rotate
import com.github.noamm9.utils.dungeons.DungeonListener
import com.github.noamm9.utils.dungeons.enums.DungeonClass
import com.github.noamm9.utils.items.ItemUtils.skyblockId
import com.github.noamm9.utils.location.LocationUtils
import kotlinx.coroutines.*
import net.minecraft.core.BlockPos
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import java.util.concurrent.*
import java.util.concurrent.atomic.*
import kotlin.math.abs
import kotlin.math.min

object AutoI4: Feature("Fully Automated I4") {
    private val rotationTime by SliderSetting("Rotation Time", 170, 0, 250, 1).withDescription("Time (ms) to interpolate rotations when aiming at dev block targets. &eSet to 0 to disable the auto rotation.").section("Shooting")
    private val predictSetting by ToggleSetting("Predictions", true).withDescription("Enables prediction logic to aim at the next target block.")

    private val rodSetting by ToggleSetting("Auto Rod", true).section("Actions")
    private val maskSetting by ToggleSetting("Auto Mask", true)
    private val leapSetting by ToggleSetting("Auto Leap", true)
    private val leapToMelody by ToggleSetting("Leap To Melody").showIf { leapSetting.value }.withDescription("AutoLeaps to whoever has melody terminal open. overwrites the 'Leap Priority' option")
    private val leapPriorities = listOf(DungeonClass.Tank, DungeonClass.Mage, DungeonClass.Healer, DungeonClass.Archer)

    private val swapOrder by DropdownSetting("Swap Order", 0, listOf("Rod First", "Mask First")).showIf { rodSetting.value && maskSetting.value }
    private val preferredLeapClass by DropdownSetting("Leap Priority", 0, leapPriorities.map { it.name }).showIf { leapSetting.value }

    private val debuffSetting by ToggleSetting("Auto Debuff").withDescription("Storm dies > charge last breath and aim at goldor > prefire > swap to terminator and aim at the board. &eYou must be on the device when Storm dies.")
    private val releaseTick by SliderSetting("Release Tick before Goldor", 5, 1, 20, 1, "t").withDescription("Prefire last breath this many ticks before to goldor start").showIf { debuffSetting.value }

    private val debugSetting by ToggleSetting("Debug Messages").withDescription("Prints what Auto I4 is about to do and what it is doing in chat: timers, shots, rod/mask swaps, leap target choice and every leap step.").section("Debug")

    private const val GOLDER_START_MESSAGE = "[BOSS] Goldor: Who dares trespass into my domain?"
    private const val STORM_DEATH_MESSAGE = "[BOSS] Storm: I should have known that I stood no chance."
    private val lastBreathIds = setOf("LAST_BREATH", "STARRED_LAST_BREATH")
    private val DEBUFF_AIM_POS = BlockPos(91, 117, 42).center
    private val BOARD_CENTER = I4Helper.devBlocks[4].center
    private const val GOLDOR_START_TICKS = 64
    private const val LB_POOL_TICK = 14

    private val doneCoords = ConcurrentHashMap.newKeySet<BlockPos>()
    private val debuffTimer = AtomicInteger(- 1)
    private val tickTimer = AtomicInteger(- 1)
    @Volatile private var melodyLeapTargetName: String? = null
    @Volatile private var hasChangedMask = false
    @Volatile private var hasRodSwapped = false
    @Volatile private var hasAlerted = false
    @Volatile private var hasLeaped = false
    @Volatile private var lastOnDev = false

    private val activeEmerald = AtomicReference<BlockPos?>(null)
    private val lastAttemptTime = AtomicLong(0L)
    @Volatile private var watchdogJob: Job? = null

    override fun init() {
        register<ChatMessageEvent> {
            if (! LocationUtils.inBoss || LocationUtils.dungeonFloorNumber != 7) return@register
            val msg = event.unformattedText
            MelodyDisplay.parseMelodyMessage(msg)?.let { melody ->
                melodyLeapTargetName = melody.name
            }

            if (debuffSetting.value && msg == STORM_DEATH_MESSAGE) {
                dbg("Storm died, starting debuff: Last Breath charge at tick $LB_POOL_TICK, release at tick ${GOLDOR_START_TICKS - releaseTick.value} (on device: ${I4Helper.isOnDev()})")
                debuffTimer.set(0)
            }
            else if (msg == GOLDER_START_MESSAGE) {
                resetDebuff()
                val onDev = I4Helper.isOnDev()
                if (onDev) holdTerm()
                ThreadUtils.setTimeout(30_000L) { tickTimer.set(- 1) }
                tickTimer.set(0)
                dbg("Goldor started, I4 timer running (on device: $onDev). Plan: ${plannedActions()}")
            }
            else if (msg.contains("completed a device!")) {
                val who = I4Helper.DEVICE_DONE_REGEX.find(msg)?.groupValues?.get(1)
                val timer = tickTimer.get()
                val onDev = I4Helper.isOnDev()
                if (! (timer >= 0 && onDev && leapSetting.value)) {
                    if (who == mc.user.name) dbg("device complete ignored: timer=$timer (needs >= 0), onDev=$onDev, autoLeap=${leapSetting.value}")
                    return@register
                }
                if (who != mc.user.name) return@register dbg("device completed by $who, not you (${mc.user.name}), ignoring")
                dbg("you completed the device at tick $timer, queueing leap")
                onComplete()
            }
        }

        register<TickEvent.Server> {
            if (debuffTimer.get() != - 1) {
                if (! I4Helper.isOnDev() && debuffTimer.get() > 10) {
                    dbg("debuff cancelled, not on the device")
                    resetDebuff()
                }
                else {
                    val release = GOLDOR_START_TICKS - releaseTick.value
                    val t = debuffTimer.incrementAndGet()

                    when (t) {
                        LB_POOL_TICK -> {
                            val slot = PlayerUtils.findHotbarSlot { it.skyblockId in lastBreathIds }

                            if (slot == null) {
                                dbg("no last breath in hotbar, debuff cancelled")
                                resetDebuff()
                            }
                            else queue {
                                PlayerUtils.swapToSlot(slot)
                                mc.options.keyUse.isDown = true
                                PlayerUtils.rotateSmoothly(DEBUFF_AIM_POS, rotationTime.value.toLong())
                            }
                        }

                        release -> mc.options.keyUse.isDown = false
                        release + 2 -> {
                            if (player.isUsingItem) debuffTimer.decrementAndGet().also { return@register }
                            queue {
                                holdTerm()
                                PlayerUtils.rotateSmoothly(BOARD_CENTER, rotationTime.value.toLong())
                            }
                        }
                    }

                    if (t in LB_POOL_TICK + 1 until release) mc.options.keyUse.isDown = true
                    if (t > GOLDOR_START_TICKS + 10) resetDebuff()
                }
            }

            if (LocationUtils.inBoss && LocationUtils.dungeonFloorNumber == 7) {
                val onDev = I4Helper.isOnDev()
                if (onDev != lastOnDev) {
                    lastOnDev = onDev
                    dbg(if (onDev) "stepped on the I4 device" else "stepped off the I4 device")
                }
            }

            if (tickTimer.get() == - 1) return@register
            val timer = tickTimer.incrementAndGet()
            if (! I4Helper.isOnDev()) {
                if (timer == 203 && leapSetting.value) dbg("tick 203: backup leap skipped, not on the device")
                return@register
            }

            when (timer) {
                203 if leapSetting.value -> {
                    dbg("tick 203: device still not done, queueing backup leap")
                    queue(4, false, ::saveLeap)
                }

                140 -> {
                    if (rodSetting.value && maskSetting.value) {
                        if (swapOrder.value == 0 && ! hasChangedMask) {
                            hasChangedMask = true
                            dbg("changeMaskAction")
                            queue(3, true, PlayerUtils::changeMaskAction)
                        }
                        else if (! hasRodSwapped) {
                            hasRodSwapped = true
                            queue(2, true, PlayerUtils::rodSwap)
                            dbg("rodSwap")
                        }
                    }
                    else if (maskSetting.value && ! hasChangedMask) {
                        hasChangedMask = true
                        dbg("changeMaskAction")
                        queue(3, true, PlayerUtils::changeMaskAction)
                    }
                    else if (rodSetting.value && ! hasRodSwapped) {
                        hasRodSwapped = true
                        queue(2, true, PlayerUtils::rodSwap)
                        dbg("rodSwap")
                    }
                }

                70 -> {
                    if (rodSetting.value && maskSetting.value) {
                        if (swapOrder.value == 0) {
                            if (! hasRodSwapped) {
                                hasRodSwapped = true
                                queue(2, true, PlayerUtils::rodSwap)
                                dbg("rodSwap")
                            }
                        }
                        else {
                            hasChangedMask = true
                            dbg("changeMaskAction")
                            queue(3, true, PlayerUtils::changeMaskAction)
                        }

                    }
                    else if (rodSetting.value && ! hasRodSwapped) {
                        hasRodSwapped = true
                        queue(2, true, PlayerUtils::rodSwap)
                        dbg("rodSwap")
                    }
                    else if (maskSetting.value) {
                        hasChangedMask = true
                        queue(3, true, PlayerUtils::changeMaskAction)
                        dbg("changeMaskAction")
                    }
                }
            }
        }

        register<BlockChangeEvent> {
            if (! LocationUtils.inBoss || LocationUtils.dungeonFloorNumber != 7) return@register
            if (! I4Helper.isOnDev()) {
                val timer = tickTimer.get()
                reset()
                tickTimer.set(timer)
                return@register
            }

            if (event.pos !in I4Helper.devBlocks) return@register
            if (event.oldBlock == Blocks.EMERALD_BLOCK && event.newBlock == Blocks.DYED_TERRACOTTA.blue()) {
                doneCoords.add(event.pos)
                dbg("hit ${event.pos.toShortString()} (${doneCoords.size} done)")
                if (activeEmerald.get() == event.pos) {
                    activeEmerald.set(null)
                }
                return@register
            }

            if (event.newBlock != Blocks.EMERALD_BLOCK) return@register
            if (! player.mainHandItem.item.equalsOneOf(Items.BOW, Items.FISHING_ROD)) return@register dbg("emerald at ${event.pos.toShortString()} but not holding a bow/rod, not shooting")

            activeEmerald.set(event.pos)
            lastAttemptTime.set(DungeonListener.currentTime)
            checkStall()

            if (rotationTime.value <= 0) return@register dbg("emerald at ${event.pos.toShortString()}, auto rotation off (Rotation Time = 0)")
            dbg("emerald at ${event.pos.toShortString()}, queueing shot")
            queue(1) {
                shootAtBlock(event.pos)

                if (predictSetting.value) {
                    val next = I4Helper.prediction ?: I4Helper.getPredictionTarget(event.pos, doneCoords) ?: return@queue
                    dbg("predicted next block ${next.toShortString()}, pre-aiming")
                    shootAtBlock(next)
                }
            }
        }
    }

    override fun onDisable() {
        super.onDisable()
        reset()
    }

    private fun checkStall() {
        if (watchdogJob?.isActive == true) return
        if (rotationTime.value <= 0) return
        watchdogJob = scope.launch {
            while (isActive && enabled && I4Helper.isOnDev()) {
                delay(100)

                val target = activeEmerald.get() ?: continue
                if (WorldUtils.getBlockAt(target) != Blocks.EMERALD_BLOCK) continue
                if (DungeonListener.currentTime - lastAttemptTime.get() < 20) continue

                lastAttemptTime.set(DungeonListener.currentTime)
                dbg("${target.toShortString()} still not hit after 1s, reshooting")
                queue(2) { shootAtBlock(target) }
            }
        }

        watchdogJob?.invokeOnCompletion { watchdogJob = null }
    }

    private fun getEmerald(vararg exclude: BlockPos?) = I4Helper.devBlocks.find {
        if (it in exclude) return@find false
        if (it in doneCoords) return@find false
        if (it == activeEmerald.get()) return@find false
        WorldUtils.getBlockAt(it) == Blocks.EMERALD_BLOCK
    }

    private suspend fun shootAtBlock(pos: BlockPos) {
        if (! enabled) return
        val (yaw, pitch) = calcYawPitch(
            when (pos) {
                I4Helper.prediction -> I4Helper.predictionAim !!
                I4Helper.target -> I4Helper.targetAim !!
                else -> I4Helper.getTargetVector(pos, doneCoords)
            }
        )

        val block = suspend {
            waitTicks()
            PlayerUtils.rightClick()
        }

        getEmerald(pos)?.let { newer ->
            activeEmerald.set(newer)
            lastAttemptTime.set(DungeonListener.currentTime)
            return shootAtBlock(newer)
        }

        val currentYaw = MathUtils.normalizeYaw(player.yRot)
        val currentPitch = MathUtils.normalizePitch(player.xRot)
        val targetYaw = MathUtils.normalizeYaw(yaw)
        val targetPitch = MathUtils.normalizePitch(pitch)
        val tolerance = 1f

        dbg("shooting ${pos.toShortString()}")
        if (abs(currentYaw - targetYaw) <= tolerance && abs(currentPitch - targetPitch) <= tolerance) return block()

        val startTime = System.currentTimeMillis()
        val duration = rotationTime.value.toDouble()
        while (true) {
            if (! enabled) return
            val newerDuring = getEmerald(pos)
            if (newerDuring != null) {
                doneCoords.add(pos)
                activeEmerald.set(newerDuring)
                lastAttemptTime.set(DungeonListener.currentTime)
                return shootAtBlock(newerDuring)
            }

            val elapsed = System.currentTimeMillis() - startTime
            val progress = min(elapsed.toDouble() / duration, 1.0)

            if (progress >= 1) {
                rotate(targetYaw, targetPitch)
                block()
                break
            }

            val easedProgress = easeInOutCubic(progress).toFloat()
            val newYaw = interpolateYaw(currentYaw, targetYaw, easedProgress)
            val newPitch = lerp(currentPitch, targetPitch, easedProgress).toFloat()
            rotate(newYaw, newPitch)
            delay(1)
        }
    }

    private suspend fun saveLeap() {
        dbg("saveLeap: running (leapSetting=${leapSetting.value}, hasLeaped=$hasLeaped)")
        if (! leapSetting.value) return
        if (hasLeaped) return
        hasLeaped = true
        tickTimer.set(- 1)

        waitTicks { DungeonListener.refreshTeammates() }

        val aliveTeammates = DungeonListener.dungeonTeammatesNoSelf.filterNot { it.isDead }
        val preferredClass = leapPriorities[preferredLeapClass.value]
        val melodyTarget = melodyLeapTargetName?.takeIf { leapToMelody.value }?.let { name ->
            aliveTeammates.find { it.name == name }
        }

        dbg("leap candidates: ${aliveTeammates.joinToString { "${it.name} (${it.clazz})" }.ifEmpty { "none" }} | priority: $preferredClass${if (leapToMelody.value) ", melody: ${melodyLeapTargetName ?: "nobody"}" else ""}")

        val target = melodyTarget
            ?: aliveTeammates.find { it.clazz == preferredClass }
            ?: leapPriorities.firstNotNullOfOrNull { priority ->
                aliveTeammates.find { it.clazz == priority }
            } ?: return ChatUtils.modMessage("&cAuto Leap: no alive teammate to leap to! cached: ${DungeonListener.dungeonTeammatesNoSelf.joinToString { "${it.name} (${it.clazz}${if (it.isDead) ", dead" else ""})" }}")

        dbg("saveLeap: picked ${target.name} (${target.clazz})")
        leapAction(target, ::dbg)
        // don't hang the action queue forever if the leap didn't land (cooldown, target not in menu, etc.)
        val left = withTimeoutOrNull(3000) { while (I4Helper.isOnDev()) delay(50) } != null
        dbg(if (left) "leap done, off the device" else "still on the device 3s after leaping, giving up")
        ActionUtils.reset()
    }

    private fun onComplete() {
        if (hasAlerted) return
        hasAlerted = true
        tickTimer.set(- 1)
        queue(4, false, ::saveLeap)
    }

    private fun plannedActions() = buildList {
        val rod = rodSetting.value
        val mask = maskSetting.value
        when {
            rod && mask && swapOrder.value == 0 -> { add("rod at tick 70"); add("mask at tick 140") }
            rod && mask -> { add("mask at tick 70"); add("rod at tick 140") }
            rod -> add("rod at tick 70")
            mask -> add("mask at tick 70")
        }
        if (leapSetting.value) add(
            "leap to " + (if (leapToMelody.value) "melody, else " else "") + leapPriorities[preferredLeapClass.value] +
                " when the device is done (backup at tick 203)"
        )
    }.ifEmpty { listOf("nothing (all actions off)") }.joinToString(", ")

    private fun dbg(msg: String) {
        if (debugSetting.value || "i4" in NoammAddons.debugFlags) ChatUtils.modMessage("&8[I4] &7$msg")
    }

    private fun holdTerm() = PlayerUtils.findHotbarSlot { it.skyblockId == "TERMINATOR" }?.let(PlayerUtils::swapToSlot)
    private fun resetDebuff() = run { if (debuffTimer.getAndSet(- 1) in LB_POOL_TICK .. GOLDOR_START_TICKS - releaseTick.value) mc.options.keyUse.isDown = false }

    private fun reset() {
        tickTimer.set(- 1)
        doneCoords.clear()
        hasChangedMask = false
        hasRodSwapped = false
        hasLeaped = false
        hasAlerted = false
        melodyLeapTargetName = null
        activeEmerald.set(null)
        lastAttemptTime.set(0)
        watchdogJob?.cancel()
        watchdogJob = null
        resetDebuff()
    }
}
//#endif