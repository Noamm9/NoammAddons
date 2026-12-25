package com.github.noamm9.ui.clickgui

import com.github.noamm9.NoammAddons.MOD_ID
import com.github.noamm9.compat.scanCodeCompat
import com.github.noamm9.config.ConfigManager
import com.github.noamm9.features.Feature
import com.github.noamm9.features.IFeatureWindow
import com.github.noamm9.ui.clickgui.components.*
import com.github.noamm9.ui.clickgui.components.settings.Style
import com.github.noamm9.ui.clickgui.enums.CategoryType
import com.github.noamm9.ui.clickgui.enums.WindowClickAction
import com.github.noamm9.ui.hud.HudEditorScreen
import com.github.noamm9.ui.utils.*
import com.github.noamm9.utils.ColorUtils.withAlpha
import com.github.noamm9.utils.GuiUtils
import com.github.noamm9.utils.Utils
import com.github.noamm9.utils.render.Render2D.drawCenteredString
import com.github.noamm9.utils.render.Render2D.drawLine
import com.github.noamm9.utils.render.Render2D.drawRect
import com.github.noamm9.utils.render.Render2D.drawTexture
import com.github.noamm9.utils.render.Render2D.drawVerticalGradient
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.*
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import java.awt.Color

class ClickGuiScreen: Screen(Component.literal("ClickGUI")) {
    private companion object {
        const val windowCascadeOffset = 18f
        const val searchbarButtonSize = 22f
    }

    private val discordTexture = Identifier.fromNamespaceAndPath(MOD_ID, "textures/gui/discord.png")
    private val categoryPanels = mutableListOf<CategoryPanel>()
    private val configWindows = mutableListOf<FeatureWindow>()
    var searchQuery = ""

    private val searchHandler = TextInputHandler(
        textProvider = { searchQuery },
        textSetter = { searchQuery = it }
    )

    init {
        CategoryType.entries.forEachIndexed { index, category ->
            categoryPanels.add(CategoryPanel(category, 20 + (index * (CategoryPanel.WIDTH + 10)), 20, this))
        }
    }

    override fun extractRenderState(context: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        val mX = Resolution.getMouseX(mouseX.toDouble())
        val mY = Resolution.getMouseY(mouseY.toDouble())
        Resolution.push(context)

        context.drawVerticalGradient(0, 0, Resolution.width, Resolution.height, Color(0, 0, 0, 100), Color(0, 0, 0, 150))
        context.drawSearchBar(mX.toFloat(), mY.toFloat())
        context.drawHudButton(mX.toFloat(), mY.toFloat())
        context.drawProfilesButton(mX.toFloat(), mY.toFloat())
        context.drawDiscordButton(mX.toFloat(), mY.toFloat())

        val draggingPanel = categoryPanels.find { it.dragging }
        categoryPanels.forEach { if (it != draggingPanel) it.render(context, mX, mY) }
        draggingPanel?.render(context, mX, mY)

        val hoveredWindow = configWindows.lastOrNull { it.contains(mX.toFloat(), mY.toFloat()) }
        configWindows.forEachIndexed { index, window -> window.render(context, mX, mY, index == configWindows.lastIndex, window == hoveredWindow) }

        val cursor = configWindows.asReversed().firstNotNullOfOrNull { it.cursorAt(mX.toFloat(), mY.toFloat()) }
        if (cursor == null) MouseHelper.resetCursor()
        else MouseHelper.setCursor(cursor)

        TooltipManager.draw(context, Resolution.width, Resolution.height)
        Resolution.pop(context)
    }

    private fun GuiGraphicsExtractor.drawSearchBar(mX: Float, mY: Float) {
        val bw = 150f
        val bh = 22f
        val bx = (Resolution.width / 2) - (bw / 2)
        val by = Resolution.height - 40

        drawRect(bx, by, bw, bh, Color(15, 15, 15, 200))

        val borderColor = if (searchHandler.listening) Style.accentColor else Color(255, 255, 255, 30)
        drawRect(bx, by + bh - 2, bw, 2f, borderColor)

        searchHandler.x = bx
        searchHandler.y = by
        searchHandler.width = bw
        searchHandler.height = bh

        if (searchQuery.isEmpty() && ! searchHandler.listening) {
            drawCenteredString("§8Search...", Resolution.width / 2, by + 7, Color.GRAY, shadow = false)
        }
        else searchHandler.draw(this, mX, mY)
    }

    private fun GuiGraphicsExtractor.drawHudButton(mX: Float, mY: Float) {
        val x = searchHandler.x + searchHandler.width + 6f
        val y = searchHandler.y + (searchHandler.height - searchbarButtonSize) / 2f

        val hovered = isOverHudButton(mX, mY)
        val borderColor = if (hovered) Style.accentColor else Color(255, 255, 255, 30)

        drawRect(x, y, searchbarButtonSize, searchbarButtonSize, Color(15, 15, 15, 200))
        drawRect(x, y + searchbarButtonSize - 2f, searchbarButtonSize, 2f, borderColor)

        val cx = x + searchbarButtonSize / 2f
        val cy = y + searchbarButtonSize / 2f
        val s = 8.485281f

        val diamondColor = if (hovered) Style.accentColor.withAlpha(40) else Color(255, 255, 255, 12)
        val iconColor = if (hovered) Style.accentColor else Color.WHITE

        pose().pushMatrix()
        pose().translate(cx, cy)
        pose().rotate(45f)
        pose().scale(s, s)
        pose().translate(- 0.5f, - 0.5f)
        fill(0, 0, 1, 1, diamondColor.rgb)
        pose().popMatrix()

        drawLine(cx, cy - 3f, cx, cy + 3f, iconColor)
        drawLine(cx - 3f, cy, cx + 3f, cy, iconColor)
        drawLine(cx - 2f, cy - 3f, cx, cy - 5f, iconColor)
        drawLine(cx + 2f, cy - 3f, cx, cy - 5f, iconColor)
        drawLine(cx - 2f, cy + 3f, cx, cy + 5f, iconColor)
        drawLine(cx + 2f, cy + 3f, cx, cy + 5f, iconColor)
        drawLine(cx - 3f, cy - 2f, cx - 5f, cy, iconColor)
        drawLine(cx - 3f, cy + 2f, cx - 5f, cy, iconColor)
        drawLine(cx + 3f, cy - 2f, cx + 5f, cy, iconColor)
        drawLine(cx + 3f, cy + 2f, cx + 5f, cy, iconColor)
    }

    private fun GuiGraphicsExtractor.drawProfilesButton(mX: Float, mY: Float) {
        val x = searchHandler.x + searchHandler.width + searchbarButtonSize + 12f
        val y = searchHandler.y + (searchHandler.height - searchbarButtonSize) / 2f

        val hovered = isOverProfilesButton(mX, mY)
        val borderColor = if (hovered) Style.accentColor else Color(255, 255, 255, 30)
        val iconColor = if (hovered) Style.accentColor else Color.WHITE

        drawRect(x, y, searchbarButtonSize, searchbarButtonSize, Color(15, 15, 15, 200))
        drawRect(x, y + searchbarButtonSize - 2f, searchbarButtonSize, 2f, borderColor)

        for (row in 0 until 3) {
            val rowY = y + 6f + row * 4f - 0.5
            drawRect(x + 5f, rowY, 2f, 2f, iconColor)
            drawRect(x + 9f, rowY, 8f, 2f, iconColor)
        }
    }

    private fun GuiGraphicsExtractor.drawDiscordButton(mX: Float, mY: Float) {
        val x = searchHandler.x - 6f - searchbarButtonSize
        val y = searchHandler.y + (searchHandler.height - searchbarButtonSize) / 2f

        val hovered = isOverDiscordButton(mX, mY)
        val borderColor = if (hovered) Style.accentColor else Color(255, 255, 255, 30)

        drawRect(x, y, searchbarButtonSize, searchbarButtonSize, Color(15, 15, 15, 200))
        drawRect(x, y + searchbarButtonSize - 2f, searchbarButtonSize, 2f, borderColor)

        val iconSize = 18f
        val ix = x + (searchbarButtonSize - iconSize) / 2f
        val iy = y + (searchbarButtonSize - iconSize) / 2f
        drawTexture(discordTexture, ix, iy, iconSize, iconSize)
    }

    override fun mouseClicked(mouseButtonEvent: MouseButtonEvent, bl: Boolean): Boolean {
        val mx = Resolution.getMouseX(mouseButtonEvent.x)
        val my = Resolution.getMouseY(mouseButtonEvent.y)
        val button = mouseButtonEvent.button()

        configWindows.asReversed().find { it.contains(mx.toFloat(), my.toFloat()) }?.let { window ->
            focusWindow(window)
            searchHandler.listening = false

            when (window.mouseClicked(mx, my, button)) {
                WindowClickAction.CLOSE -> {
                    window.clearFocus()
                    window.onClose()
                    configWindows.remove(window)
                }

                WindowClickAction.CONSUMED -> {}
            }
            return true
        }

        configWindows.forEach { it.clearFocus() }

        categoryPanels.find { it.isMouseOverHeader(mx.toDouble(), my.toDouble()) }?.let { clickedPanel ->
            clickedPanel.mouseClicked(mx.toDouble(), my.toDouble(), button)
            searchHandler.listening = false
            return true
        }

        if (isOverHudButton(mx.toFloat(), my.toFloat())) {
            if (button == InputConstants.MOUSE_BUTTON_LEFT) GuiUtils.setScreen(HudEditorScreen())
            return true
        }

        if (isOverProfilesButton(mx.toFloat(), my.toFloat())) {
            if (button == InputConstants.MOUSE_BUTTON_LEFT) openWindow(ProfilesWindow())
            return true
        }

        if (isOverDiscordButton(mx.toFloat(), my.toFloat())) {
            if (button == InputConstants.MOUSE_BUTTON_LEFT) Utils.openDiscordLink()
            return true
        }

        if (searchHandler.mouseClicked(mx.toFloat(), my.toFloat(), mouseButtonEvent)) return true

        categoryPanels.asReversed().find { it.isMouseOver(mx, my) }?.let { panel ->
            panel.mouseClicked(mx.toDouble(), my.toDouble(), button)
            return true
        }

        return super.mouseClicked(mouseButtonEvent, bl)
    }

    override fun mouseReleased(mouseButtonEvent: MouseButtonEvent): Boolean {
        val button = mouseButtonEvent.button()

        searchHandler.mouseReleased()
        configWindows.forEach { it.mouseReleased(button) }
        categoryPanels.forEach { it.mouseReleased(button) }
        return super.mouseReleased(mouseButtonEvent)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, horizontal: Double, vertical: Double): Boolean {
        val mx = Resolution.getMouseX(mouseX)
        val my = Resolution.getMouseY(mouseY)

        configWindows.asReversed().find { it.contains(mx.toFloat(), my.toFloat()) }?.let { window ->
            focusWindow(window)
            window.mouseScrolled(mx, my, vertical)
            return true
        }

        categoryPanels.asReversed().find { it.isMouseOver(mx, my) }?.let { panel ->
            panel.handleScroll(vertical)
            return true
        }

        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical)
    }

    override fun charTyped(characterEvent: CharacterEvent): Boolean {
        configWindows.lastOrNull()?.let { window ->
            if (window.charTyped(characterEvent.codepoint.toChar())) {
                return true
            }
        }

        if (searchHandler.keyTyped(characterEvent)) return true
        return super.charTyped(characterEvent)
    }

    override fun keyPressed(keyEvent: KeyEvent): Boolean {
        configWindows.lastOrNull()?.let { window ->
            if (window.keyPressed(keyEvent.key, keyEvent.scanCodeCompat, keyEvent.modifiers)) return true
            if (keyEvent.key == InputConstants.KEY_ESCAPE) {
                window.clearFocus()
                window.onClose()
                configWindows.remove(window)
                return true
            }
        }

        if (searchHandler.keyPressed(keyEvent)) return true
        if (keyEvent.hasControlDown() && keyEvent.input() == InputConstants.KEY_F) {
            searchHandler.listening = ! searchHandler.listening
            return true
        }

        return super.keyPressed(keyEvent)
    }

    fun openFeatureWindow(feature: Feature, preferredX: Float? = null, preferredY: Float? = null) {
        openWindow((feature as? IFeatureWindow)?.run { feature.createWindow() } ?: FeatureConfigWindow(feature), preferredX, preferredY)
    }

    fun openWindow(window: FeatureWindow, preferredX: Float? = null, preferredY: Float? = null) {
        searchHandler.listening = false

        configWindows.find { it.feature == window.feature && it::class == window::class }?.let {
            focusWindow(it)
            return
        }

        val offset = configWindows.size * windowCascadeOffset
        val startX = preferredX ?: (((Resolution.width - window.defaultWidth) / 2f) + offset)
        val startY = preferredY ?: (((Resolution.height - window.defaultHeight) / 2f) + offset)

        configWindows.add(window.also { it.place(startX, startY) })
    }

    fun isWindowOpen(feature: Feature) = configWindows.any { it.feature == feature }

    fun isMouseOverConfigWindow(mouseX: Int, mouseY: Int) = configWindows.asReversed().any { it.contains(mouseX.toFloat(), mouseY.toFloat()) }

    private fun isOverHudButton(mX: Float, mY: Float): Boolean {
        val x = searchHandler.x + searchHandler.width + 6f
        val y = searchHandler.y + (searchHandler.height - searchbarButtonSize) / 2f
        return mX in x .. (x + searchbarButtonSize) && mY in y .. (y + searchbarButtonSize)
    }

    private fun isOverProfilesButton(mX: Float, mY: Float): Boolean {
        val x = searchHandler.x + searchHandler.width + searchbarButtonSize + 12f
        val y = searchHandler.y + (searchHandler.height - searchbarButtonSize) / 2f
        return mX in x .. (x + searchbarButtonSize) && mY in y .. (y + searchbarButtonSize)
    }

    private fun isOverDiscordButton(mX: Float, mY: Float): Boolean {
        val x = searchHandler.x - 6f - searchbarButtonSize
        val y = searchHandler.y + (searchHandler.height - searchbarButtonSize) / 2f
        return mX in x .. (x + searchbarButtonSize) && mY in y .. (y + searchbarButtonSize)
    }

    private fun focusWindow(window: FeatureWindow) {
        configWindows.filter { it != window }.forEach { it.clearFocus() }
        configWindows.remove(window)
        configWindows.add(window)
    }

    override fun removed() {
        configWindows.forEach {
            it.clearFocus()
            it.onClose()
        }
        configWindows.clear()
        searchHandler.listening = false
        MouseHelper.resetCursor()
        ConfigManager.save()
    }
}