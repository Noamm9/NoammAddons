package com.github.noamm9.features.impl.floor7.terminals.sim

import com.github.noamm9.NoammAddons.mc
import com.github.noamm9.event.EventBus
import com.github.noamm9.event.impl.TerminalEvent
import com.github.noamm9.features.impl.floor7.terminals.TerminalClick
import com.github.noamm9.features.impl.floor7.terminals.TerminalSolver
import com.github.noamm9.features.impl.floor7.terminals.impl.MelodyTerminal
import com.github.noamm9.features.impl.floor7.terminals.impl.RubixTerminal
import com.github.noamm9.utils.*
import com.github.noamm9.utils.NumbersUtils.toFixed
import com.mojang.blaze3d.platform.InputConstants
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack

class TerminalSimScreen(private val sim: SimTerminal): Screen(Component.literal("Terminal Simulator")) {
    private val clickedSlots = mutableListOf<TerminalClick>()
    private var openTime = 0L
    private var fcDelay = 0

    val terminal = sim.terminal

    override fun added() {
        super.added()
        terminal.reset()
        TerminalSolver.resetLayout()
        sim.generate()
        clickedSlots.clear()
        openTime = System.currentTimeMillis()
        fcDelay = TerminalSolver.fcDelay.random()

        if (terminal is MelodyTerminal) sim.items.forEach { (slot, stack) -> terminal.solve(sim.items, sim.title, slot, stack) }
        else terminal.solve(sim.items, sim.title, 0, ItemStack.EMPTY)
    }

    override fun extractBackground(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) = Unit

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        TerminalSolver.renderTerminal(graphics, terminal, sim.items)
    }

    override fun mouseClicked(event: MouseButtonEvent, isDoubleClick: Boolean): Boolean {
        click(event.button())
        return true
    }

    override fun keyPressed(keyEvent: KeyEvent): Boolean {
        when (keyEvent.key) {
            KeyMappingHelper.getBoundKeyOf(mc.options.keyInventory).value -> onClose()
            KeyMappingHelper.getBoundKeyOf(mc.options.keyDrop).value -> click(InputConstants.MOUSE_BUTTON_LEFT)
            else -> return super.keyPressed(keyEvent)
        }

        return true
    }

    override fun tick() = sync(sim.tick())

    override fun onClose() = GuiUtils.setScreen(TerminalSimSelectorScreen())

    override fun removed() {
        terminal.reset()
        EventBus.post(TerminalEvent.Close)
        super.removed()
    }

    override fun isPauseScreen() = false

    private fun click(button: Int) {
        if (isFirstClickDelay()) return

        val click = with(TerminalSolver) { terminal.hoveredClick(button) } ?: return
        applyClick(click)
    }

    fun click(click: TerminalClick) {
        if (isFirstClickDelay()) return
        applyClick(click)
    }

    private fun applyClick(click: TerminalClick) {
        terminal.onSlotClick(click.slotId)
        clickedSlots.add(click)
        TerminalSolver.playClickSound()

        ThreadUtils.scheduledTask(1) {
            if (mc.gui.screen() !== this) return@scheduledTask
            sync(sim.click(click))
        }
    }

    private fun sync(changedSlots: List<Int>) {
        if (terminal !is RubixTerminal) for (slot in changedSlots) {
            terminal.solve(sim.items, sim.title, slot, sim.items[slot] ?: ItemStack.EMPTY)
            if (terminal !is MelodyTerminal) clickedSlots.forEach(terminal::predict)
        }

        if (! (sim.isSolved() || (terminal !is MelodyTerminal && terminal.solution.isEmpty()))) return
        val seconds = (System.currentTimeMillis() - openTime) / 1000.0
        TerminalSolver.playCompSound()
        ChatUtils.modMessage("§a${terminal.displayName} §7completed in §f${seconds.toFixed(2)}s")
        GuiUtils.setScreen(
            if (TerminalSolver.simAutoNext.value) TerminalSimScreen(
                if (TerminalSimSelectorScreen.clickedRandom) SimTerminal.all.random() else sim
            )
            else TerminalSimSelectorScreen()
        )
    }

    fun isFirstClickDelay() = System.currentTimeMillis() - openTime < fcDelay
}