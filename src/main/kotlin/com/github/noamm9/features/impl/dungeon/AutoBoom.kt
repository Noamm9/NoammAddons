package com.github.noamm9.features.impl.dungeon

//#if CHEAT

import com.github.noamm9.config.types.ToggleSetting
import com.github.noamm9.event.impl.PlayerInteractEvent
import com.github.noamm9.features.Feature
import com.github.noamm9.utils.PlayerUtils
import com.github.noamm9.utils.Scheduler
import com.github.noamm9.utils.WorldUtils
import com.github.noamm9.utils.items.ItemUtils.skyblockId
import com.github.noamm9.utils.location.LocationUtils
import net.minecraft.core.Direction
import net.minecraft.world.level.block.Blocks

object AutoBoom: Feature("Automatically uses Superboom TNT on boom-able blocks.") {

    private val onlyInDungeon by ToggleSetting("Only in dungeon", true)
    private val disableWhileHoldingDungeonbreaker by ToggleSetting(
        "Disable on Dungeonbreaker",
        true
    )

    private val swapBackToLastHeldItem by ToggleSetting(
        "Swap back to last held item",
        false
    )

    private val boomableBlocks = setOf(
        Blocks.CRACKED_STONE_BRICKS,
        Blocks.INFESTED_CRACKED_STONE_BRICKS
    )

    private var lastTriggeredPos = net.minecraft.core.BlockPos.ZERO

    override fun init() {
        register<PlayerInteractEvent.LEFT_CLICK.BLOCK> {

            if (onlyInDungeon.value && !LocationUtils.inDungeon) {
                lastTriggeredPos = net.minecraft.core.BlockPos.ZERO
                return@register
            }

            if (disableWhileHoldingDungeonbreaker.value &&
                event.item?.skyblockId == "DUNGEONBREAKER"
            ) {
                lastTriggeredPos = net.minecraft.core.BlockPos.ZERO
                return@register
            }

            val pos = event.pos
            val block = WorldUtils.getBlockAt(pos)

            if (block !in boomableBlocks) {
                lastTriggeredPos = net.minecraft.core.BlockPos.ZERO
                return@register
            }

            if (lastTriggeredPos == pos) return@register

            val hasAdjacentCrackedBlock = Direction.entries.any { direction ->
                WorldUtils.getBlockAt(pos.relative(direction)) in boomableBlocks
            }

            if (!hasAdjacentCrackedBlock) return@register

            val currentItem = event.item?.skyblockId

            val slot = when (currentItem) {
                "SUPERBOOM_TNT", "INFINITE_SUPERBOOM_TNT" ->
                    player.inventory.selectedSlot

                else -> PlayerUtils.findHotbarSlot {
                    it.skyblockId == "SUPERBOOM_TNT"
                } ?: PlayerUtils.findHotbarSlot {
                    it.skyblockId == "INFINITE_SUPERBOOM_TNT"
                } ?: return@register
            }

            val previousSlot = player.inventory.selectedSlot
            lastTriggeredPos = pos
            PlayerUtils.swapToSlot(slot)
            PlayerUtils.rightClick()

            if (swapBackToLastHeldItem.value && previousSlot != slot) {
                Scheduler.schedule(150, 2) {
                    if (player.inventory.selectedSlot == slot) {
                        PlayerUtils.swapToSlot(previousSlot)
                    }
                }
            }

            event.isCanceled = true
        }
    }
}

//#endif

