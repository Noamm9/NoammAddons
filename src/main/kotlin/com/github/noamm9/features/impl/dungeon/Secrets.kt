package com.github.noamm9.features.impl.dungeon

import com.github.noamm9.config.types.*
import com.github.noamm9.event.impl.*
import com.github.noamm9.features.Feature
import com.github.noamm9.features.IFeatureWindow
import com.github.noamm9.init.ModCompatibility
import com.github.noamm9.utils.*
import com.github.noamm9.utils.ChatUtils.unformattedText
import com.github.noamm9.utils.ColorUtils.withAlpha
import com.github.noamm9.utils.Utils.send
import com.github.noamm9.utils.dungeons.DungeonUtils.REDSTONE_KEY
import com.github.noamm9.utils.dungeons.DungeonUtils.WITHER_ESSENCE
import com.github.noamm9.utils.dungeons.enums.SecretType
import com.github.noamm9.utils.dungeons.map.utils.ScanUtils
import com.github.noamm9.utils.location.LocationUtils
import com.github.noamm9.utils.render.Render2D.drawString
import com.github.noamm9.utils.render.RenderHelper.width
import com.github.noamm9.utils.render.world.Render3D.renderBlock
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.inventory.MenuType
import net.minecraft.world.level.block.*
import net.minecraft.world.level.block.entity.SkullBlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.AttachFace
import net.minecraft.world.phys.shapes.VoxelShape
import java.util.concurrent.*

object Secrets: Feature(), IFeatureWindow {
    private val secretClicked by ToggleSetting("Highlight Clicked Secret").withDescription("Highlights the block of a secret when you interact with it.").section("Secret Clicked")
    private val displayTime by SliderSetting("Highlight Time", 2.0, 0.5, 5.0, 0.1).withDescription("How long (in seconds) the highlight box remains visible.").showIf { secretClicked.value }
    private val secretClickedColor by ColorSetting("Highlight Color", Utils.favoriteColor.withAlpha(50)).withDescription("The color of the secret highlight box.").showIf { secretClicked.value }
    private val mode by DropdownSetting("Render Mode", 2, listOf("Fill", "Outline", "Filled Outline")).withDescription("Choose how the box is rendered.").showIf { secretClicked.value }
    private val phase by ToggleSetting("See Through Walls").withDescription("If enabled, the highlight will be visible through other blocks.").showIf { secretClicked.value }

    private val secretSound by ToggleSetting("Secret Sound").withDescription("Plays a sound effect when a secret is clicked/found.").section("Secret Sound")
    private val playSound = createSoundSettings("Sound", SoundEvents.EXPERIENCE_ORB_PICKUP) { secretSound.value }

    private val hudDisplay by ToggleSetting("Secret HUD", true).withDescription("Displays the current room's secrets on screen.").section("HUD")
    private val hudPrefix by TextInputSetting("HUD Prefix", "Secrets:").withDescription("The text before the secret count of the room")

    //#if CHEAT
    private val lever by ToggleSetting("Lever").withDescription("Expand block Lever hitbox.").section("Secret Hitboxes")
    private val leverSize by SliderSetting("Lever Hitbox Size", 1.0, 8.0 / 16.0, 1.0, 0.01).showIf { lever.value }
    @JvmStatic val button by ToggleSetting("Button").withDescription("Expand button hitbox.")
    private val buttonSize by SliderSetting("Button Hitbox Size", 1.0, 6.0 / 16.0, 1.0, 0.01).showIf { button.value }
    @JvmStatic val skull by ToggleSetting("Skulls").withDescription("Full block Skull hitbox.")
    @JvmStatic val mushroom by ToggleSetting("Mushroom").withDescription("Full block Mushroom hitbox.")

    private val secretsTb by ToggleSetting("Secrets Triggerbot").section("Triggerbot")
    private val closeChest by ToggleSetting("Close Chest").withDescription("Automatically closes the secret chest for you.")
    private val clickDelay by SliderSetting("Interact Delay", 200, 0, 700, 1, "ms").showIf { secretsTb.value }
    private val leverInBoss by ToggleSetting("Lever In Boss").withDescription("Clicks levers in the boss room, regardless of the Lever option.").showIf { secretsTb.value }
    private val shit by MultiCheckboxSetting(
        "TB Options", mutableMapOf(
            "Chest" to false,
            "Lever" to false,
            "Skull" to false,
            "Mimic" to false
        )
    ).showIf { secretsTb.value }

    private var lastTbClicks = mutableMapOf<BlockPos, Long>()
    //#endif

    private val clicked = ConcurrentHashMap<BlockPos, Long>()
    private var lastPlayed = System.currentTimeMillis()

    override fun init() {
        hudElement("Secret Hud", { hudDisplay.value }, { LocationUtils.inDungeon && ! LocationUtils.inBoss }) { ctx, example ->
            val line = if (example) "${if (hudPrefix.value.isBlank()) "" else "&7${hudPrefix.value} "}&c3&7/&a7"
            else {
                val max = ActionBarParser.maxSecrets ?: return@hudElement 0f to 0f
                val current = ActionBarParser.secrets ?: return@hudElement 0f to 0f
                val prefix = if (hudPrefix.value.isBlank()) "" else "&7${hudPrefix.value} "

                "$prefix${ColorUtils.colorCodeByPercent(current, max)}$current&7/&a$max"
            }

            ctx.drawString(line, 0, 0)
            return@hudElement line.width() to 9f
        }

        register<RenderWorldEvent> {
            if (clicked.isEmpty()) return@register

            val outline = mode.value.equalsOneOf(1, 2)
            val fill = mode.value.equalsOneOf(0, 2)

            for ((pos, time) in clicked) {
                if (time + (displayTime.value * 1000) < System.currentTimeMillis()) {
                    clicked.remove(pos)
                    continue
                }

                event.ctx.renderBlock(pos, secretClickedColor.value, outline, fill, phase.value)
            }
        }

        register<DungeonEvent.SecretEvent> {
            if (secretSound.value) {
                if (event.type == SecretType.ITEM && System.currentTimeMillis() - lastPlayed < 2000) return@register
                if (event.type == SecretType.CHEST) lastPlayed = System.currentTimeMillis()
                if (clicked.containsKey(event.pos)) return@register
                playSound()
            }

            if (secretClicked.value) {
                if (clicked.containsKey(event.pos)) return@register
                clicked[event.pos] = System.currentTimeMillis()
            }
        }

        //#if CHEAT
        register<MainThreadPacketReceivedEvent.Pre> {
            if (! closeChest.value) return@register
            if (! LocationUtils.inDungeon) return@register
            if (LocationUtils.inBoss) return@register
            val packet = event.packet as? ClientboundOpenScreenPacket ?: return@register
            if (! packet.type.equalsOneOf(MenuType.GENERIC_9x3, MenuType.GENERIC_9x6)) return@register
            if (! packet.title.unformattedText.equalsOneOf("Chest", "Large Chest")) return@register
            ServerboundContainerClosePacket(packet.containerId).send()
            event.isCanceled = true
        }

        register<TickEvent.Start> {
            if (! secretsTb.value) return@register
            if (mc.gui.screen() != null) return@register
            if (! LocationUtils.inDungeon) return@register
            if (LocationUtils.inBoss && ! leverInBoss.value) return@register
            val looking = PlayerUtils.getSelectionBlock() ?: return@register
            val state = WorldUtils.getStateAt(looking)

            if (LocationUtils.P3Section == 2) {
                val isAlreadyPowered = state.hasProperty(LeverBlock.POWERED) && state.getValue(LeverBlock.POWERED)
                if (looking in blackListedLevers || (looking in allowedLevers && isAlreadyPowered)) return@register
            }

            val lastClick = lastTbClicks[looking] ?: 0
            val now = System.currentTimeMillis()
            if (now - lastClick < clickDelay.value) return@register
            val block = WorldUtils.getBlockAt(looking)

            val shouldClick = when (block) {
                is SkullBlock if shit["Skull"] -> (level.getBlockEntity(looking) as? SkullBlockEntity)?.ownerProfile?.partialProfile()?.id.toString().equalsOneOf(*WITHER_ESSENCE, *REDSTONE_KEY)
                Blocks.CHEST if shit["Chest"] -> ScanUtils.currentRoom?.name != "Three Weirdos"
                Blocks.TRAPPED_CHEST if shit["Mimic"] -> true
                Blocks.LEVER if (LocationUtils.inBoss || shit["Lever"]) -> ScanUtils.currentRoom?.name != "Water Board"
                else -> return@register
            }

            if (LocationUtils.inBoss && block !== Blocks.LEVER) return@register

            if (shouldClick) {
                PlayerUtils.rightClick()
                lastTbClicks[looking] = now
            }
        }

        register<GameStartEvent> { if (lever.value || button.value) ModCompatibility.disableBlockstateCulling() }
        //#endif
    }

    //#if CHEAT
    override fun onEnable() {
        super.onEnable()
        if (lever.value || button.value) ModCompatibility.disableBlockstateCulling()
    }

    @JvmStatic
    fun getButtonShape(state: BlockState) = attachedShape(state, buttonSize.value * 16.0, if (state.getValue(ButtonBlock.POWERED)) 1.0 else 2.0)

    @JvmStatic
    fun getLeverShape(state: BlockState) = attachedShape(state, leverSize.value * 16.0, leverSize.value * 16.0)

    private fun attachedShape(state: BlockState, size: Double, depth: Double): VoxelShape {
        val min = 8.0 - size / 2.0
        val max = 8.0 + size / 2.0

        return when (state.getValue(FaceAttachedHorizontalDirectionalBlock.FACE)) {
            AttachFace.FLOOR -> Block.box(min, 0.0, min, max, depth, max)
            AttachFace.CEILING -> Block.box(min, 16.0 - depth, min, max, 16.0, max)
            else -> when (state.getValue(FaceAttachedHorizontalDirectionalBlock.FACING)) {
                Direction.SOUTH -> Block.box(min, min, 0.0, max, max, depth)
                Direction.EAST -> Block.box(0.0, min, min, depth, max, max)
                Direction.WEST -> Block.box(16.0 - depth, min, min, 16.0, max, max)
                else -> Block.box(min, min, 16.0 - depth, max, max, 16.0)
            }
        }
    }

    private val blackListedLevers = listOf(
        BlockPos(61, 136, 142), BlockPos(60, 136, 142),
        BlockPos(59, 136, 142), BlockPos(62, 135, 142),
        BlockPos(61, 135, 142), BlockPos(59, 135, 142),
        BlockPos(58, 135, 142), BlockPos(62, 134, 142),
        BlockPos(61, 134, 142), BlockPos(59, 134, 142),
        BlockPos(58, 134, 142), BlockPos(61, 133, 142),
        BlockPos(60, 133, 142), BlockPos(59, 133, 142)
    )

    val allowedLevers = listOf(
        BlockPos(58, 133, 142),
        BlockPos(62, 133, 142),
        BlockPos(60, 134, 142),
        BlockPos(60, 135, 142),
        BlockPos(58, 136, 142),
        BlockPos(62, 136, 142)
    )

    @JvmStatic
    fun isValidLever(pos: BlockPos): Boolean {
        if (! enabled) return false
        if (! lever.value) return false
        if (pos in blackListedLevers && LocationUtils.dungeonFloorNumber == 7) return false
        return true
    }
    //#endif
}