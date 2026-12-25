package com.github.noamm9.ui.clickgui.components

import com.github.noamm9.NoammAddons.mc
import com.github.noamm9.config.ConfigManager
import com.github.noamm9.features.impl.dev.ClickGui
import com.github.noamm9.ui.clickgui.components.settings.Style
import com.github.noamm9.ui.notification.NotificationManager
import com.github.noamm9.ui.utils.ScrollState
import com.github.noamm9.ui.utils.TextInputHandler
import com.github.noamm9.utils.ColorUtils.withAlpha
import com.github.noamm9.utils.render.Render2D.drawBorder
import com.github.noamm9.utils.render.Render2D.drawCenteredString
import com.github.noamm9.utils.render.Render2D.drawRect
import com.github.noamm9.utils.render.Render2D.drawString
import com.github.noamm9.utils.render.Render2D.scissor
import com.github.noamm9.utils.render.RenderHelper.width
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.input.*
import java.awt.Color

class ProfilesWindow: FeatureWindow(ClickGui) {
    override val title = "Config Profiles"
    override val defaultWidth = 300f
    override val defaultHeight = 220f
    override val minWidth = 280f
    override val minHeight = 140f

    private var configs = emptyList<String>()
    private var current = ""
    private var pendingDelete: String? = null

    private var draft = ""
    private var nameTaken = false
    private var notice: String? = null
    private var nameInput = createNameInput()

    private val scroll = ScrollState()

    private val inputHeight = 18f
    private val buttonWidth = 44f
    private val rowHeight = 20f
    private val rowStep = rowHeight + 3f
    private val copyWidth = 30f
    private val deleteWidth = 16f

    private val barY get() = y + titleBarHeight + 8f
    private val importX get() = x + width - windowPadding - buttonWidth
    private val createX get() = importX - 4f - buttonWidth
    private val listX get() = x + windowPadding
    private val listW get() = width - windowPadding * 2 - 6f
    private val listTop get() = barY + inputHeight + 16f
    private val listH get() = y + height - windowPadding - listTop
    private val deleteX get() = listX + listW - deleteWidth
    private val copyX get() = deleteX - copyWidth
    private val canAdd get() = draft.isNotEmpty() && ! nameTaken

    init {
        refresh()
    }

    override fun drawContent(context: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val mx = mouseX.toFloat()
        val my = mouseY.toFloat()

        drawNameBar(context, mx, my)
        drawConfigs(context, mx, my)
    }

    private fun drawNameBar(ctx: GuiGraphicsExtractor, mx: Float, my: Float) {
        nameInput.x = x + windowPadding
        nameInput.y = barY
        nameInput.width = createX - 4f - nameInput.x
        nameInput.height = inputHeight

        ctx.drawRect(nameInput.x, nameInput.y, nameInput.width, nameInput.height, Color(8, 8, 8, 220))
        ctx.drawBorder(nameInput.x, nameInput.y, nameInput.width, nameInput.height, if (nameInput.listening) Style.accentColor else Color(255, 255, 255, 30))
        if (draft.isEmpty() && ! nameInput.listening) ctx.drawString("&8New config name", nameInput.x + 4f, nameInput.y + 5f)
        else nameInput.draw(ctx, mx, my)

        drawButton(ctx, "Create", createX, mx, my)
        drawButton(ctx, "Import", importX, mx, my)

        val hint = if (nameTaken) "&eThat name is already taken" else notice ?: "&8Import reads a copied config from your clipboard"
        ctx.drawString(hint, x + windowPadding, barY + inputHeight + 4f)
    }

    private fun drawButton(ctx: GuiGraphicsExtractor, text: String, buttonX: Float, mx: Float, my: Float) {
        val isHovered = canAdd && hovered && isOverButton(buttonX, mx, my)
        ctx.drawRect(buttonX, barY, buttonWidth, inputHeight, if (isHovered) Style.accentColor.withAlpha(200) else Color(255, 255, 255, 18))
        ctx.drawCenteredString(if (canAdd) text else "&8$text", buttonX + buttonWidth / 2, barY + 5f)
    }

    private fun drawConfigs(ctx: GuiGraphicsExtractor, mx: Float, my: Float) {
        scroll.update(configs.size * rowStep - 3f, listH)
        scroll.mouseDragged(my)

        ctx.scissor(listX, listTop, listW, listH)

        val hoveredIndex = if (hovered) rowAt(mx, my) else null
        configs.forEachIndexed { index, config ->
            val rowY = rowY(index)
            if (rowY + rowHeight < listTop || rowY > listTop + listH) return@forEachIndexed

            val isCurrent = config == current
            val isHovered = index == hoveredIndex

            ctx.drawRect(listX, rowY, listW, rowHeight, Color(255, 255, 255, if (isHovered) 24 else 10))
            ctx.drawRect(listX, rowY, 2f, rowHeight, if (isCurrent) Style.accentColor else Color(255, 255, 255, 40))
            ctx.drawString(config, listX + 8f, rowY + 6f, if (isCurrent) Style.accentColor else Color.WHITE)

            when {
                config == pendingDelete -> ctx.drawCenteredString("&cDelete?", copyX + (copyWidth + deleteWidth) / 2, rowY + 6f)
                isHovered -> {
                    ctx.drawCenteredString("Copy", copyX + copyWidth / 2, rowY + 6f, if (mx in copyX ..< deleteX) Color.WHITE else Color.GRAY)
                    if (config != "default") ctx.drawCenteredString("✕", deleteX + deleteWidth / 2, rowY + 6f, if (mx >= deleteX) Color.RED else Color.GRAY)
                }

                isCurrent -> ctx.drawString("&7Active", listX + listW - "Active".width() - 6f, rowY + 6f)
            }
        }

        ctx.disableScissor()

        scroll.drawScrollbar(ctx, x + width - windowPadding - 2f, listTop, 2f, listH, mx, my)
    }

    override fun onMouseClicked(mouseX: Float, mouseY: Float, button: Int) {
        val confirmedDelete = pendingDelete
        pendingDelete = null
        notice = null

        val event = MouseButtonEvent(mouseX.toDouble(), mouseY.toDouble(), MouseButtonInfo(button, 0))
        if (nameInput.mouseClicked(mouseX, mouseY, event)) return
        if (button != InputConstants.MOUSE_BUTTON_LEFT) return
        if (scroll.mouseClicked(mouseX, mouseY)) return

        if (isOverButton(createX, mouseX, mouseY)) return createConfig()
        if (isOverButton(importX, mouseX, mouseY)) return importConfig()

        val config = configs.getOrNull(rowAt(mouseX, mouseY) ?: return) ?: return
        when {
            config == confirmedDelete && mouseX >= copyX -> {
                ConfigManager.deleteConfig(config)
                refresh()
            }

            mouseX >= deleteX -> if (config != "default") pendingDelete = config
            mouseX >= copyX -> copyConfig(config)
            else -> loadConfig(config)
        }
        Style.playClickSound(1f)
    }

    private fun createConfig() {
        if (! canAdd) return
        ConfigManager.save()
        if (ConfigManager.createConfig(draft)) clearDraft()
        else notice = "&cCould not create \"$draft\""
        refresh()
        Style.playClickSound(1f)
    }

    private fun importConfig() {
        if (! canAdd) return
        if (ConfigManager.importConfig(draft, mc.keyboardHandler.clipboard)) clearDraft()
        else notice = "&cYour clipboard has no valid config"
        refresh()
        Style.playClickSound(1f)
    }

    private fun loadConfig(config: String) {
        if (config == current) return
        ConfigManager.save()
        ConfigManager.changeConfig(config)
        refresh()
        if (config != current) notice = "&cCould not load \"$config\""
    }

    private fun copyConfig(config: String) {
        mc.keyboardHandler.clipboard = ConfigManager.exportConfig(config) ?: return
        NotificationManager.push("Config Profiles", "Copied &b$config&f to your clipboard.")
    }

    private fun refresh() {
        configs = ConfigManager.getConfigs().keys.sortedWith(compareBy({ it != "default" }, { it.lowercase() }))
        current = ConfigManager.currentConfig
        nameTaken = ConfigManager.configExists(draft)
    }

    private fun createNameInput() = TextInputHandler(::draft) {
        draft = it
        nameTaken = ConfigManager.configExists(it)
        notice = null
    }.apply {
        maxLength = 32
        inputFilter = { text -> text.filter { it in 'A' .. 'Z' || it in 'a' .. 'z' || it in '0' .. '9' || it == '_' || it == '-' } }
    }

    private fun clearDraft() {
        nameInput.resetState()
        draft = ""
        notice = null
        nameInput = createNameInput()
    }

    override fun onMouseReleased(button: Int) {
        scroll.mouseReleased()
        nameInput.mouseReleased()
    }

    override fun mouseScrolled(mouseX: Int, mouseY: Int, delta: Double): Boolean {
        if (! contains(mouseX.toFloat(), mouseY.toFloat())) return false
        scroll.scroll((delta * rowStep * 2).toFloat())
        return true
    }

    override fun keyPressed(keyCode: Int, scanCode: Int, modifiers: Int): Boolean {
        if (nameInput.listening && keyCode == InputConstants.KEY_RETURN) {
            createConfig()
            return true
        }
        return nameInput.keyPressed(KeyEvent(keyCode, scanCode, modifiers))
    }

    override fun charTyped(codePoint: Char) = nameInput.keyTyped(CharacterEvent(codePoint.code))

    override fun clearFocus() {
        nameInput.resetState()
        pendingDelete = null
    }

    private fun rowY(index: Int) = listTop - scroll.value + index * rowStep

    private fun rowAt(mouseX: Float, mouseY: Float): Int? {
        if (mouseX < listX || mouseX > listX + listW || mouseY < listTop || mouseY > listTop + listH) return null
        val index = ((mouseY - listTop + scroll.value) / rowStep).toInt()
        if (index !in configs.indices || mouseY > rowY(index) + rowHeight) return null
        return index
    }

    private fun isOverButton(buttonX: Float, mouseX: Float, mouseY: Float) =
        mouseX >= buttonX && mouseX <= buttonX + buttonWidth && mouseY >= barY && mouseY <= barY + inputHeight
}
