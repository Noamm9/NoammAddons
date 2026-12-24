package com.github.noamm9.features.impl.dungeon

import com.github.noamm9.config.ConfigHolder
import com.github.noamm9.config.types.*
import com.github.noamm9.event.impl.DungeonEvent
import com.github.noamm9.features.Feature
import com.github.noamm9.init.NetworkLoop.electionData
import com.github.noamm9.utils.*
import com.github.noamm9.utils.dungeons.map.handlers.ScoreTracker
import com.github.noamm9.utils.location.LocationUtils
import com.github.noamm9.utils.network.data.ElectionData
import com.github.noamm9.utils.render.Render2D.drawString
import com.github.noamm9.utils.render.RenderHelper.width
import net.minecraft.sounds.SoundEvents

object ScoreCalculator: Feature("Shows the score of the dungeon run.") {
    private val forcePaul by DropdownSetting("Force Paul", 0, listOf("Automatic", "Always on", "Always off")).jsonName("Force Paul dropdown")
    private val hudElement by ToggleSetting("HUD Element")
    private val hideInBoss by ToggleSetting("Hide in Boss").withDescription("Hides the score HUD in the dungeon boss room.").showIf { hudElement.value }
    private val sendMimic by ToggleSetting("Send Mimic Message", true)
    private val sendPrince by ToggleSetting("Send Prince Message", true)
    private val sendBat by ToggleSetting("Send Bat Message", true)

    private val sendMsg270 by ToggleSetting("270 score message").section("270")
    private val msg270 by TextInputSetting("Message", "270 Score!").showIf { sendMsg270.value }
    private val title270 by ToggleSetting("270 score Title")
    private val titleMsg270 by TextInputSetting("Title Message", "&e270 Score!").showIf { title270.value }

    private val sendMsg300 by ToggleSetting("300 score message").section("300")
    private val msg300 by TextInputSetting("Message ", "300 Score!").showIf { sendMsg300.value }
    private val title300 by ToggleSetting("300 score Title")
    private val titleMsg300 by TextInputSetting("Title Message ", "&c300 Score!").showIf { title300.value }

    private data class Milestone(
        val score: Int,
        val sendMessage: ConfigHolder<Boolean>,
        val message: ConfigHolder<String>,
        val sendTitle: ConfigHolder<Boolean>,
        val title: ConfigHolder<String>
    )

    private val milestones by lazy {
        setOf(
            Milestone(270, sendMsg270, msg270, title270, titleMsg270),
            Milestone(300, sendMsg300, msg300, title300, titleMsg300)
        )
    }

    override fun init() {
        hudElement(
            "ScoreCalculator",
            enabled = hudElement::value,
            shouldDraw = { LocationUtils.inDungeon && (! hideInBoss.value || ! LocationUtils.inBoss) }
        ) { ctx, demoMode ->
            val text = if (demoMode) "&eScore: &a300"
            else "&eScore: " + ColorUtils.colorizeScore(ScoreTracker.score)

            ctx.drawString(text, 0, 0)
            return@hudElement text.width() to 9f
        }

        register<DungeonEvent.Score> { milestones.filter { it.score > event.oldScore && it.score <= event.score }.forEach(::triggerMilestone) }
        register<DungeonEvent.MimicKilled> { if (sendMimic.value) ChatUtils.sendPartyMessage("Mimic Killed") }
        register<DungeonEvent.PrinceKilled> { if (sendPrince.value) ChatUtils.sendPartyMessage("Prince Killed") }
        register<DungeonEvent.BatKilled> { if (sendBat.value) ChatUtils.sendPartyMessage("Bat Killed") }
    }

    private fun triggerMilestone(m: Milestone) {
        if (m.sendMessage.value) ChatUtils.sendPartyMessage(m.message.value)
        if (m.sendTitle.value) ChatUtils.showTitle(m.title.value)

        val timeStr = NumbersUtils.formatTime(ScoreTracker.secondsElapsed * 1000).ifEmpty { "0s" }
        val floorColor = if (LocationUtils.isMasterMode) "&c" else "&a"
        val floorName = LocationUtils.dungeonFloor ?: "?"

        ChatUtils.modMessage("&e${m.score}&a score reached in &6$timeStr &f|| $floorColor$floorName.")
        repeat(2) { SoundUtils.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, 0.25f, 0f) }
    }

    fun isPaul() = when (forcePaul.value) {
        0 -> {
            val mayorPerks = mutableListOf<ElectionData.Perk>()
            electionData.mayor.perks.let(mayorPerks::addAll)
            electionData.minister?.perk?.let(mayorPerks::add)
            mayorPerks.any { it.name == "EZPZ" }
        }

        1 -> true
        else -> false
    }
}