package com.github.noamm9.features.impl.floor7

import com.github.noamm9.config.types.ColorSetting
import com.github.noamm9.config.types.MultiCheckboxSetting
import com.github.noamm9.event.impl.*
import com.github.noamm9.features.Feature
import com.github.noamm9.utils.ChatUtils.unformattedText
import com.github.noamm9.utils.location.LocationUtils
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket
import net.minecraft.world.entity.boss.wither.WitherBoss
import java.awt.Color

object WitherESP: Feature(
    "Highlights all Withers in F7.",
    //#if LEGIT
    //!name = "Wither Highlight",
    //#endif
    jsonName = "Wither ESP"
) {
    private val withers by MultiCheckboxSetting(
        "Withers", mutableMapOf(
            "Maxor" to true,
            "Storm" to true,
            "Goldor" to true,
            "Necron" to true
        )
    ).withDescription("Which Withers to highlight.")

    private val maxorColor by ColorSetting("Maxor", Color(88, 4, 164), false).showIf { withers["Maxor"] }.section("Colors")
    private val stormColor by ColorSetting("Storm", Color(0, 208, 255), false).showIf { withers["Storm"] }
    private val goldorColor by ColorSetting("Goldor", Color.WHITE, false).showIf { withers["Goldor"] }
    private val necronColor by ColorSetting("Necron", Color.RED, false).showIf { withers["Necron"] }

    private enum class Wither(val color: ColorSetting) {
        MAXOR(maxorColor),
        STORM(stormColor),
        GOLDOR(goldorColor),
        NECRON(necronColor)
    }

    private var currentWither: WitherBoss? = null
    private var currentType = Wither.MAXOR

    override fun init() {
        register<WorldChangeEvent> {
            currentWither = null
            currentType = Wither.MAXOR
        }

        register<MainThreadPacketReceivedEvent.Post> {
            if (! isValidLoc()) return@register
            when (val packet = event.packet) {
                is ClientboundSetEntityDataPacket -> {
                    val entity = level.getEntity(packet.id) as? WitherBoss ?: return@register
                    if (entity.isInvisible || entity.invulnerableTicks == 800) return@register
                    currentWither = entity
                }

                is ClientboundRemoveEntitiesPacket -> {
                    if (packet.entityIds.any { currentWither?.id == it }) currentWither = null
                }
            }
        }

        register<BossBarUpdateEvent> {
            if (! isValidLoc()) return@register
            val bossName = event.name.unformattedText
            Wither.entries.find { bossName.contains(it.name, ignoreCase = true) }?.let {
                currentType = it
            }
        }

        register<CheckEntityGlowEvent> {
            if (! isValidLoc() || event.entity != currentWither) return@register
            if (! withers[currentType.color.name]) return@register
            event.color = currentType.color.value
        }
    }

    private fun isValidLoc() = LocationUtils.dungeonFloorNumber == 7 && LocationUtils.inBoss && LocationUtils.F7Phase != 5
}