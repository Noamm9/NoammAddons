package com.github.noamm9.features.impl.dungeon

//#if CHEAT

import com.github.noamm9.config.types.ToggleSetting
import com.github.noamm9.event.impl.MouseClickEvent
import com.github.noamm9.features.Feature
import com.github.noamm9.utils.*
import com.github.noamm9.utils.MathUtils.toVec
import com.github.noamm9.utils.dungeons.DungeonUtils
import com.github.noamm9.utils.items.ItemUtils.skyblockId
import com.github.noamm9.utils.location.LocationUtils
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.core.Direction
import net.minecraft.world.level.block.Blocks

object AutoBoom: Feature("Automatically uses Superboom TNT on boom-able blocks.") {
    private val disableWhileHoldingDungeonbreaker by ToggleSetting("Disable with Dungeonbreaker", true)
    private val swapBackToLastHeldItem by ToggleSetting("Swap back to last held item")

    private val boomableBlocks = setOf(
        Blocks.INFESTED_CRACKED_STONE_BRICKS,
        Blocks.CRACKED_STONE_BRICKS
    )

    override fun init() {
        register<MouseClickEvent> {
            if (! event.button.equalsOneOf(InputConstants.MOUSE_BUTTON_LEFT, InputConstants.MOUSE_BUTTON_RIGHT)) return@register
            if (event.action != InputConstants.PRESS) return@register
            if (! LocationUtils.inDungeon) return@register
            if (mc.gui.screen() != null) return@register
            val pos = PlayerUtils.getSelectionBlock() ?: return@register

            if (disableWhileHoldingDungeonbreaker.value && player.mainHandItem.skyblockId == "DUNGEONBREAKER") return@register

            if (LocationUtils.inBoss) {
                val gate = DungeonUtils.p3Gates[LocationUtils.P3Section] ?: return@register
                if (pos.toVec() !in gate.box) return@register
            }
            else {
                if (WorldUtils.getBlockAt(pos) !in boomableBlocks) return@register
                if (Direction.entries.none { d -> WorldUtils.getBlockAt(pos.relative(d)) in boomableBlocks }) return@register
            }

            val slot = when (player.mainHandItem.skyblockId) {
                "SUPERBOOM_TNT", "INFINITE_SUPERBOOM_TNT" -> return@register
                else -> PlayerUtils.findHotbarSlot { it.skyblockId == "SUPERBOOM_TNT" } ?: PlayerUtils.findHotbarSlot { it.skyblockId == "INFINITE_SUPERBOOM_TNT" } ?: return@register
            }

            val lastSlot = player.inventory.selectedSlot
            PlayerUtils.swapToSlot(slot, debug = false)

            if (swapBackToLastHeldItem.value && lastSlot != slot) ThreadUtils.scheduledTask(2) {
                if (player.inventory.selectedSlot == slot) PlayerUtils.swapToSlot(lastSlot, debug = false)
            }
        }
    }
}
//#endif