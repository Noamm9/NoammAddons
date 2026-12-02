package com.github.noamm9.utils.dungeons

import com.github.noamm9.NoammAddons.mc
import com.github.noamm9.features.impl.dungeon.ScoreCalculator
import com.github.noamm9.init.NetworkLoop.electionData
import com.github.noamm9.utils.MathUtils.aabb
import com.github.noamm9.utils.equalsOneOf
import com.github.noamm9.utils.network.data.ElectionData
import net.minecraft.core.BlockPos
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.SkullBlock
import net.minecraft.world.level.block.entity.SkullBlockEntity
import net.minecraft.world.phys.AABB

object DungeonUtils {
    val FLOOR_NAMES = listOf("ENTRANCE", "ONE", "TWO", "THREE", "FOUR", "FIVE", "SIX", "SEVEN")
    val floorEnterRegex = Regex("""-+\s.+ entered.+The Catacombs, (?:Floor [IVX]+|Entrance)!\s-+""")
    val WITHER_ESSENCE = setOf("2865274b-3097-394e-8149-ec629c72d850", "e0f3e929-869e-3dca-9504-54c666ee6f23").toTypedArray()
    val REDSTONE_KEY = setOf("fed95410-aba1-39df-9b95-1d4f361eb66e").toTypedArray()

    @JvmStatic
    fun isSecret(pos: BlockPos): Boolean {
        val block = mc.level?.getBlockState(pos)?.block ?: Blocks.AIR

        return when {
            block is SkullBlock -> (mc.level?.getBlockEntity(pos) as? SkullBlockEntity)?.ownerProfile?.partialProfile()?.id.toString().equalsOneOf(*WITHER_ESSENCE, *REDSTONE_KEY)
            block.equalsOneOf(Blocks.CHEST, Blocks.TRAPPED_CHEST, Blocks.LEVER) -> true
            else -> false
        }
    }

    fun isPaul(): Boolean {
        if (ScoreCalculator.forcePaul.value) return true
        val mayorPerks = mutableListOf<ElectionData.Perk>()
        electionData.mayor.perks.let(mayorPerks::addAll)
        electionData.minister?.perk?.let(mayorPerks::add)
        return mayorPerks.any { it.name == "EZPZ" }
    }

    val dungeonItemDrops = listOf(
        "Health Potion VIII Splash Potion", "Healing Potion 8 Splash Potion",
        "Healing Potion VIII Splash Potion", "Healing VIII Splash Potion",
        "Healing 8 Splash Potion", "Decoy", "Inflatable Jerry", "Spirit Leap",
        "Trap", "Training Weights", "Defuse Kit", "Dungeon Chest Key",
        "Treasure Talisman", "Revive Stone", "Architect's First Draft",
        "Secret Dye", "Candycomb"
    )

    val p3Gates = mapOf(
        1 to Gate(BlockPos(103, 134, 123), aabb(95, 114, 122, 106, 134, 124)),
        2 to Gate(BlockPos(17, 134, 135), aabb(18, 114, 127, 19, 134, 138)),
        3 to Gate(BlockPos(5, 134, 49), aabb(14, 114, 51, 1, 134, 49))
    )

    class Gate(val pos: BlockPos, val box: AABB)
}