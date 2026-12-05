package com.github.noamm9.features.impl.floor7.terminals.impl

import com.github.noamm9.features.impl.floor7.terminals.TerminalClick
import com.github.noamm9.features.impl.floor7.terminals.TerminalSolver
import com.github.noamm9.utils.items.ItemUtils.hasModelOverride
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.awt.Color
import kotlin.reflect.KMutableProperty0


sealed class Terminal {
    abstract val titleRegex: Regex
    abstract val slotCount: Int
    abstract val gridSize: Pair<Int, Int>

    abstract val displayName: String
    open val trackProgress = true

    val gridSlots by lazy {
        val (width, height) = gridSize
        val startCol = (9 - width) / 2
        (0 until height).flatMap { row -> (0 until width).map { col -> (row + 1) * 9 + startCol + col } }
    }

    val solution = mutableListOf<TerminalClick>()
    private var totalClicks = - 1

    protected abstract fun onSlotUpdate(items: Map<Int, ItemStack>, title: String, updatedSlot: Int, updatedItem: ItemStack): Boolean
    open fun onSlotClick(slot: Int) = Unit

    fun solve(items: Map<Int, ItemStack>, title: String, updatedSlot: Int, updatedItem: ItemStack): Boolean {
        solution.clear()
        if (! onSlotUpdate(items, title, updatedSlot, updatedItem)) return false

        if (trackProgress) refreshProgress()
        return true
    }

    // anything but background panes outside the grid, or a model override (renders as a different item than the solver reads)
    open fun isValidLayout(items: Map<Int, ItemStack>) = items.none { (slot, stack) ->
        stack.hasModelOverride() || (slot !in gridSlots && ! stack.isEmpty && ! stack.`is`(Items.STAINED_GLASS_PANE.black()))
    }

    open fun getClickForSlot(slot: Int) = solution.find { it.slotId == slot }

    open fun predict(click: TerminalClick) {
        solution.remove(click)
    }

    open fun reset() {
        solution.clear()
        totalClicks = - 1
    }

    open fun renderSlot(ctx: GuiGraphicsExtractor, x: Number, y: Number, index: Int, click: TerminalClick, baseColor: Color) = TerminalSolver.drawSlot(ctx, x, y, baseColor)
    open fun render(ctx: GuiGraphicsExtractor, baseColor: Color, getSlotPos: (slot: Int) -> Pair<Float, Float>, mx: Float, my: Float, hoveredSlot: KMutableProperty0<Int?>) = Unit

    protected open fun remainingClicks() = solution.size
    open fun maxClicks() = totalClicks.takeIf { it > 0 }
    open fun completedClicks() = if (totalClicks == - 1) 0 else totalClicks - remainingClicks()
    open fun progressSuffix() = ""

    protected fun refreshProgress() {
        if (totalClicks == - 1) totalClicks = remainingClicks()
    }

    companion object {
        val all by lazy { Terminal::class.sealedSubclasses.mapNotNull { it.objectInstance } }

        fun fromTitle(title: String) = all.firstOrNull { it.titleRegex.matches(title) }
    }
}