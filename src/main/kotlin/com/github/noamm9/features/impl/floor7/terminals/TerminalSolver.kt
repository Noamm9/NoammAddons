package com.github.noamm9.features.impl.floor7.terminals

import com.github.noamm9.NoammAddons
import com.github.noamm9.commands.CommandBuilder
import com.github.noamm9.commands.NaCommand
import com.github.noamm9.config.types.*
import com.github.noamm9.event.impl.*
import com.github.noamm9.features.Feature
import com.github.noamm9.features.impl.floor7.terminals.impl.*
import com.github.noamm9.features.impl.floor7.terminals.sim.*
import com.github.noamm9.init.types.ICommandProvider
import com.github.noamm9.init.types.ICustomMenu
import com.github.noamm9.ui.utils.Resolution
import com.github.noamm9.utils.*
import com.github.noamm9.utils.ColorUtils.isVisible
import com.github.noamm9.utils.ColorUtils.withAlpha
import com.github.noamm9.utils.NumbersUtils.toFixed
import com.github.noamm9.utils.dungeons.DungeonListener
import com.github.noamm9.utils.dungeons.DungeonListener.DualTime
import com.github.noamm9.utils.dungeons.DungeonListener.DualTime.Companion.minus
import com.github.noamm9.utils.dungeons.enums.TerminalSection
import com.github.noamm9.utils.render.Render2D.drawBorder
import com.github.noamm9.utils.render.Render2D.drawCenteredString
import com.github.noamm9.utils.render.Render2D.drawFloatingRect
import com.github.noamm9.utils.render.Render2D.drawRainbowBorder
import com.github.noamm9.utils.render.Render2D.drawRect
import com.mojang.blaze3d.platform.InputConstants
import com.mojang.brigadier.arguments.StringArgumentType
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.protocol.game.ClientboundSoundPacket
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.item.ItemStack
import java.awt.Color

object TerminalSolver: Feature("Renders solutions for Floor 7 terminals."), ICustomMenu, ICommandProvider {
    private val redGreenTerm by ToggleSetting("Red-Green", true).section("Toggles")
    private val colorsTerm by ToggleSetting("Colors", true)
    private val startsWithTerm by ToggleSetting("Start-With", true)
    private val rubixTerm by ToggleSetting("Rubix", true)
    private val numbersTerm by ToggleSetting("Numbers", true)
    private val melodyTerm by ToggleSetting("Melody", true)

    init {
        configSettings.add(ButtonSetting("Terminal Simulator") {
            mc.execute { mc.gui.screen()?.onClose() }
            GuiUtils.setScreen(TerminalSimSelectorScreen())
        }.withDescription("Opens the Terminal Simulator. can also be open via /na termsim"))
    }

    val simAutoNext by ToggleSetting("Simulator Auto Next").hidden()

    private val soundsEnabled by ToggleSetting("Terminal Sounds", true).section("Sounds")
    private val clickSound = createSoundSettings("Click Sound", SoundEvents.NOTE_BLOCK_PLING.value(), "ClickSound") { soundsEnabled.value }
    private val completionSound = createSoundSettings("Completion Sound", SoundEvents.NOTE_BLOCK_HARP.value()) { soundsEnabled.value }

    private val scale by SliderSetting("Custom Menu's Scale", 1f, 0.1f, 2f, 0.01f).section("Settings")
    private val slotGap by SliderSetting("Slot Gap", 0f, 0f, 8f, 0.5f, "px")
    private val padding by SliderSetting("Padding", 2f, 0f, 12f, 0.5f, "px")
    private val slotStyle by DropdownSetting("Slot Style", 0, listOf("Rect", "Bordered-Rect", "Button"))
    val fcDelay by RangeSliderSetting("First Click delay", 350 to 350, 0, 400, 5, "ms").withDescription("The delay for how long a terminal will block clicks when you open it").jsonName("FCD-Random")
    val breakTimeout by SliderSetting("Break Timeout", 500, 300, 800, 50, "ms").withDescription("How long should the solver wait for a click to be confirmed by hypixel")
    private val maxCps by SliderSetting("Max CPS", 15, 1, 20, 1, " CPS").withDescription("How many drop button presses should register in a second")
    private val terminalTimes by ToggleSetting("Terminal Times").withDescription("Sends how long it took you to complete a terminal in chat")
    private val backgroundColor by ColorSetting("Background Color", Color(0, 0, 0, 100))
    private val borderColor by ColorSetting("Border Color", Color(255, 255, 255))
    private val rainbowBorder by ToggleSetting("Rainbow Border").withDescription("Animate a rainbow gradient around the terminal menu. Opacity follows Border Color.")
    private val rainbowBorderSpeed by SliderSetting("Rainbow Border Speed", 1.0, 0.1, 3.0, 0.1).showIf { rainbowBorder.value }
    private val titleColor by ColorSetting("Title Text Color", Color.WHITE)
    private val overlayTextColor by ColorSetting("Overlay Text Color", Color.WHITE)
    private val solutionColor by ColorSetting("Solution Color", Color(0, 255, 0, 130))

    val positiveColor by ColorSetting("Rubix: Positive (+)", Color(0, 114, 255, 130)).section("Rubix").showIf { rubixTerm.value }
    val negativeColor by ColorSetting("Rubix: Negative (-)", Color(205, 0, 0, 130)).showIf { rubixTerm.value }

    val showNumbers by ToggleSetting("Show Numbers").section("Numbers").showIf { numbersTerm.value }
    val firstColor by ColorSetting("1st Click Color", Color(0, 255, 0, 130)).showIf { numbersTerm.value }
    val secondColor by ColorSetting("2nd Click Color", Color(255, 255, 120, 130)).showIf { numbersTerm.value }
    val thirdColor by ColorSetting("3rd Click Color", Color(200, 0, 0, 130)).showIf { numbersTerm.value }

    val columnColor by ColorSetting("Melody: Column", Color(255, 0, 255, 130)).section("Melody").showIf { melodyTerm.value }
    val indicatorColor by ColorSetting("Melody: Indicator", Color(255, 116, 0, 130)).showIf { melodyTerm.value }
    val wrongColor by ColorSetting("Melody: Wrong", Color(255, 0, 0, 130)).showIf { melodyTerm.value }

    private val p3sim get() = mc.connection?.serverData?.ip?.contains("p3sim", ignoreCase = true) == true
    private var lastDropTime = System.currentTimeMillis()
    private var cancelSound = false

    private var openedTerminal: Terminal? = null
    private var openTime = DualTime()

    private var cachedMinCol: Int? = null
    private var cachedMinRow: Int? = null
    private var hoveredSlot: Int? = null

    override fun init() {
        register<TerminalEvent.Open> {
            resetLayout()
            cancelSound = false
            openedTerminal = event.handler
            openTime = DualTime()
        }

        register<ScreenEvent.PreRender> {
            if (! TerminalListener.inTerm) return@register
            val handler = TerminalListener.currentHandler ?: return@register
            if (! handler.enabled()) return@register
            event.isCanceled = true

            renderTerminal(event.context, handler, TerminalListener.currentItems)
        }

        register<ContainerEvent.MouseClick> {
            val handler = TerminalListener.currentHandler ?: return@register
            if (! handler.enabled()) return@register
            event.isCanceled = true
            handler.click(event.button)
        }

        register<ContainerEvent.Keyboard> {
            val handler = TerminalListener.currentHandler ?: return@register
            if (! handler.enabled()) return@register
            if (event.key.equalsOneOf(KeyMappingHelper.getBoundKeyOf(mc.options.keyInventory).value, InputConstants.KEY_ESCAPE)) return@register
            event.isCanceled = true
            if (event.key != KeyMappingHelper.getBoundKeyOf(mc.options.keyDrop).value) return@register
            if (System.currentTimeMillis() - lastDropTime < 1000 / maxCps.value) return@register
            lastDropTime = System.currentTimeMillis()

            handler.click()
        }

        register<MainThreadPacketReceivedEvent.Pre> {
            if (! soundsEnabled.value) return@register
            if (! TerminalListener.inTerm && ! cancelSound) return@register
            val packet = event.packet as? ClientboundSoundPacket ?: return@register
            if (p3sim) {
                if (packet.sound.value() != SoundEvents.EXPERIENCE_ORB_PICKUP) return@register
                if (packet.volume != 1f || packet.pitch != 1f) return@register
            }
            else {
                if (packet.sound.value() != SoundEvents.NOTE_BLOCK_PLING.value()) return@register
                if (packet.volume != 8f || packet.pitch != 4.047619f) return@register
            }

            if (cancelSound) cancelSound = false
            event.isCanceled = true
        }

        register<PacketEvent.Sent> {
            if (! soundsEnabled.value) return@register
            if (! TerminalListener.inTerm) return@register
            if (event.packet !is ServerboundContainerClickPacket) return@register
            playClickSound()
        }

        register<DungeonEvent.TerminalStageEvent.Task> {
            if (! terminalTimes.value) return@register
            if (event.task != TerminalSection.Task.TERMINAL) return@register
            if (event.player != DungeonListener.thePlayer) return@register
            val terminal = openedTerminal ?: return@register

            val time = DualTime() - openTime
            ChatUtils.modMessage("§a${terminal.displayName} §7completed in §f${(time.real / 1000.0).toFixed(2)}s §7(§b${time.ticks} ticks§7)")
        }

        register<DungeonEvent.TerminalStageEvent.Task> {
            if (! soundsEnabled.value) return@register
            if (event.task != TerminalSection.Task.TERMINAL) return@register
            if (event.player != DungeonListener.thePlayer) return@register
            cancelSound = true
            playCompSound()
        }
    }

    fun renderTerminal(ctx: GuiGraphicsExtractor, handler: Terminal, items: Map<Int, ItemStack>) {
        Resolution.push(ctx)

        val uiScale = 3f * scale.value
        val screenWidth = Resolution.width / uiScale
        val screenHeight = Resolution.height / uiScale
        val (gridWidth, gridHeight) = handler.gridSize
        val gap = slotGap.value
        val pad = padding.value
        val slotSize = 16f

        val width = gridWidth * slotSize + (gridWidth - 1) * gap
        val height = gridHeight * slotSize + (gridHeight - 1) * gap
        val offsetX = screenWidth / 2f - width / 2f
        val offsetY = screenHeight / 2f - height / 2f
        val mx = (Resolution.getMouseX() / uiScale) - offsetX
        val my = (Resolution.getMouseY() / uiScale) - offsetY

        ctx.pose().pushMatrix()
        ctx.pose().scale(uiScale, uiScale)
        ctx.pose().translate(offsetX, offsetY)

        if (titleColor.value.isVisible()) ctx.drawCenteredString(handler.displayName, width / 2f, - 15f - pad, color = titleColor.value, scale = 1.2f)
        if (backgroundColor.value.isVisible()) ctx.drawRect(- pad, - pad, width + pad * 2, height + pad * 2, backgroundColor.value)
        if (borderColor.value.isVisible()) {
            if (rainbowBorder.value) ctx.drawRainbowBorder(- pad, - pad, width + pad * 2, height + pad * 2, rainbowBorderSpeed.value, borderColor.value.alpha)
            else ctx.drawBorder(- pad, - pad, width + pad * 2, height + pad * 2, borderColor.value)
        }

        val solutionSlots = handler.solution.map { it.slotId }
        val minCol = cachedMinCol ?: if (solutionSlots.isEmpty()) 0 else solutionSlots.minOf { it % 9 }.also { cachedMinCol = it }
        val minRow = cachedMinRow ?: if (solutionSlots.isEmpty()) 0 else solutionSlots.minOf { it / 9 }.also { cachedMinRow = it }

        fun slotPos(slot: Int): Pair<Float, Float> {
            val col = slot % 9 - minCol
            val row = slot / 9 - minRow
            val x = col * (slotSize + gap)
            val y = row * (slotSize + gap)
            return x to y
        }

        hoveredSlot = run {
            if (mx < 0 || my < 0 || mx > width || my > height) return@run null

            val cell = slotSize + gap
            val col = (mx / cell).toInt() + minCol
            val row = (my / cell).toInt() + minRow

            return@run row * 9 + col
        }

        handler.solution.forEachIndexed { index, click ->
            val slot = click.slotId
            val (slotX, slotY) = slotPos(slot)

            handler.renderSlot(ctx, slotX, slotY, index, click, solutionColor.value)

            val item = items[slot]
            if (item != null && "terminal" in NoammAddons.debugFlags) {
                ctx.item(item, slotX.toInt(), slotY.toInt())
                ctx.itemDecorations(mc.font, item, slotX.toInt(), slotY.toInt())
            }
        }

        handler.render(ctx, solutionColor.value, ::slotPos, mx, my, ::hoveredSlot)

        ctx.pose().popMatrix()
        Resolution.pop(ctx)
    }


    fun spanFor(count: Int) = count * 16f + (count - 1) * slotGap.value

    fun drawSlot(ctx: GuiGraphicsExtractor, x: Number, y: Number, color: Color, w: Number = 16, h: Number = 16) {
        when (slotStyle.value) {
            0 -> ctx.drawRect(x, y, w, h, color)
            1 -> {
                ctx.drawRect(x, y, w, h, color.withAlpha(40))
                ctx.drawBorder(x, y, w, h, color)
            }

            2 -> ctx.drawFloatingRect(x, y, w, h, color.darker())
        }
    }

    fun drawCenteredText(ctx: GuiGraphicsExtractor, text: String, slotX: Number, slotY: Number) {
        val centerX = slotX.toFloat() + 8f
        val centerY = slotY.toFloat() + 8f - mc.font.lineHeight / 2
        ctx.drawCenteredString(text, centerX, centerY, color = overlayTextColor.value)
    }

    fun resetLayout() {
        cachedMinCol = null
        cachedMinRow = null
        hoveredSlot = null
    }

    fun playClickSound() {
        if (soundsEnabled.value) clickSound.invoke()
    }

    fun playCompSound() {
        if (soundsEnabled.value) completionSound.invoke()
    }

    fun Terminal.hoveredClick(button: Int? = null): TerminalClick? {
        val slot = hoveredSlot ?: return null
        return getClickForSlot(slot)?.takeIf { this !is RubixTerminal || button == if (it.btn == 0) InputConstants.MOUSE_BUTTON_LEFT else InputConstants.MOUSE_BUTTON_RIGHT }?.also(::predict)
    }

    private fun Terminal.click(button: Int? = null) {
        if (TerminalListener.checkFcDelay()) return
        hoveredClick(button)?.send()
    }

    private fun Terminal.enabled() = when (this) {
        is NumberTerminal -> numbersTerm.value
        is ColorsTerminal -> colorsTerm.value
        is MelodyTerminal -> melodyTerm.value
        is RubixTerminal -> rubixTerm.value
        is RedGreenTerminal -> redGreenTerm.value
        is StartWithTerminal -> startsWithTerm.value
    }

    override fun isActive() = TerminalListener.inTerm
    override fun CommandBuilder.command() {
        setName(*NaCommand.names)
        requires("enable $name feature first") { enabled }
        literal("termsim") {
            description("Opens the terminal simulator")
            runs { GuiUtils.setScreen(TerminalSimSelectorScreen()) }

            argument("terminal", StringArgumentType.word()) {
                suggests { SimTerminal.all.map(SimTerminal::name) + "random" }
                runs { ctx ->
                    val name = StringArgumentType.getString(ctx, "terminal")
                    val sim = if (name.equals("random", ignoreCase = true)) SimTerminal.all.random()
                    else SimTerminal.fromName(name) ?: return@runs ChatUtils.modMessage("§cUnknown terminal")
                    GuiUtils.setScreen(TerminalSimScreen(sim))
                }
            }
        }
    }
}