package com.github.noamm9.utils.items

import com.github.noamm9.features.Shortcuts
import com.github.noamm9.utils.*
import com.github.noamm9.utils.ChatUtils.unformattedText
import com.github.noamm9.utils.MathUtils.add
import com.github.noamm9.utils.dungeons.map.utils.ScanUtils
import com.github.noamm9.utils.items.ItemUtils.customData
import com.github.noamm9.utils.items.ItemUtils.skyblockId
import com.github.noamm9.utils.location.LocationUtils
import net.minecraft.core.BlockPos
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.*
import net.minecraft.world.phys.Vec3
import kotlin.jvm.optionals.getOrNull

object TeleportUtils: Shortcuts {
    fun isInteractable(block: Block) = when (block) {
        is AbstractChestBlock<*>, is BarrelBlock, is ShulkerBoxBlock, is HopperBlock, is DispenserBlock,
        is AbstractFurnaceBlock, is BrewingStandBlock, is AbstractCauldronBlock, is CraftingTableBlock,
        is EnchantingTableBlock, is AnvilBlock, is BeaconBlock, is LeverBlock, is ButtonBlock, is DiodeBlock,
        is DaylightDetectorBlock, is DoorBlock, is TrapDoorBlock, is FenceGateBlock, is FenceBlock,
        is FlowerPotBlock, is BedBlock, is NoteBlock, is JukeboxBlock, is CakeBlock,
        is DragonEggBlock -> true

        Blocks.REDSTONE_WIRE -> true

        else -> false
    }

    fun isTillable(block: Block) = when (block) {
        Blocks.GRASS_BLOCK, Blocks.DIRT, Blocks.COARSE_DIRT, Blocks.PODZOL, Blocks.MYCELIUM,
        Blocks.MOSS_BLOCK, Blocks.ROOTED_DIRT -> true

        else -> false
    }

    fun isInteractable(pos: BlockPos) = isInteractable(WorldUtils.getBlockAt(pos))
    fun isTillable(pos: BlockPos) = isTillable(WorldUtils.getBlockAt(pos))

    @Suppress("RedundantIf")
    fun canTeleport(yaw: Float, pitch: Float): Boolean {
        if (player.isPassenger) return false
        if (LocationUtils.dungeonFloorNumber == 7 && LocationUtils.inBoss) return false
        if (ActionBarParser.currentMana + ActionBarParser.overflowMana < ActionBarParser.maxMana * 0.1) return false
        if (ScanUtils.currentRoom?.data?.name.equalsOneOf("New Trap", "Old Trap", "Teleport Maze", "Boulder")) return false
        PlayerUtils.getSelectionBlock()?.let { if (isInteractable(it)) return false }
        if (isTargetingNPC(player, player.position().add(y = player.eyeHeight), MathUtils.getLookVec(yaw, pitch))) return false
        return true
    }

    fun getInfo(stack: ItemStack?): Info? {
        if (stack == null || stack.isEmpty) return null
        val sbId = stack.skyblockId
        val nbt = stack.customData

        if (sbId == "ETHERWARP_CONDUIT") return EtherwarpHelper.getEtherwarpDistance(stack)?.let { Info(it, Etherwarp) }
        if (sbId.equalsOneOf("ASPECT_OF_THE_VOID", "ASPECT_OF_THE_END")) {
            val tuners = nbt.getByte("tuned_transmission").getOrNull()?.toDouble() ?: .0

            return if (mc.options.keyShift.isDown && nbt.getByte("ethermerge").orElse(0) == 1.toByte()) {
                Info(57 + tuners, Etherwarp)
            }
            else Info(8 + tuners, InstantTransmission)
        }
        else if (nbt.getList("ability_scroll").toString().containsAll("SHADOW_WARP_SCROLL", "IMPLOSION_SCROLL", "WITHER_SHIELD_SCROLL")) {
            return Info(10.0, WitherImpact)
        }

        return null
    }


    private fun isTargetingNPC(player: Entity, startPos: Vec3, look: Vec3): Boolean {
        val maxDistance = 4.0
        val endPos = startPos.add(look.scale(maxDistance))

        val context = ClipContext(startPos, endPos, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)
        val blockHitDistance = player.level().clip(context).location.distanceTo(startPos)

        val searchBox = player.boundingBox.expandTowards(look.scale(maxDistance)).inflate(1.0)
        val entityHit = ProjectileUtil.getEntityHitResult(
            player, startPos, endPos, searchBox,
            { entity -> ! entity.isSpectator && entity != player },
            Mth.square(blockHitDistance)
        ) ?: return false

        val target = entityHit.entity.takeUnless { it.customName?.unformattedText == "CLICK" } ?: return true

        val possibleEntities = player.level().getEntities(
            target, target.boundingBox.move(0.0, - 1.0, 0.0)
        ) { it is ArmorStand }

        return possibleEntities.any { it.customName?.unformattedText == "CLICK" }
    }

    const val Etherwarp = 0
    const val InstantTransmission = 1
    const val WitherImpact = 2

    data class Info(val distance: Double, val type: Int)
    data class Prediction(val position: Vec3, val info: Info)
}