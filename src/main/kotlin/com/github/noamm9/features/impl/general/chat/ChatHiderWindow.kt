package com.github.noamm9.features.impl.general.chat

import com.github.noamm9.NoammAddons.mc
import com.github.noamm9.features.Feature
import com.github.noamm9.ui.clickgui.components.FeatureWindow
import com.github.noamm9.ui.clickgui.components.settings.Style
import com.github.noamm9.ui.utils.ScrollState
import com.github.noamm9.ui.utils.TextInputHandler
import com.github.noamm9.utils.ChatUtils.removeFormatting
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
import java.util.regex.*
import kotlin.math.*

class ChatHiderWindow(feature: Feature): FeatureWindow(feature) {
    override val title = "Chat Hider"
    override val defaultWidth = 440f
    override val defaultHeight = 360f
    override val minWidth = 220f
    override val minHeight = 180f

    private val patterns = ChatFeatures.customHiders.get().map(Regex::pattern).toMutableList()
    private val compiled = ChatFeatures.customHiders.get().toMutableList()
    private var matches = BooleanArray(0)

    private var draft = ""
    private var draftInvalid = false
    private var draftNotice: String? = null
    private var draftRegex: Regex? = null
    private var draftMatches = false
    private var addInput = createAddInput()

    private var testLine = ""
    private var testMessage = ""
    private val testInput = TextInputHandler(::testMessage) {
        testMessage = it
        testLine = it.removeFormatting()
        refreshMatches()
    }

    private var editIndex = - 1
    private var editText = ""
    private var editInvalid = false
    private var editInput: TextInputHandler? = null

    private val scroll = ScrollState()

    private val inputHeight = 18f
    private val plusSize = 18f
    private val cardHeight = 20f
    private val cardStep = cardHeight + 3f
    private val deleteWidth = 16f
    private val testStripHeight = 46f

    private val addY get() = y + titleBarHeight + 8f
    private val listX get() = x + windowPadding
    private val listW get() = width - windowPadding * 2 - 6f
    private val listTop get() = addY + inputHeight + 16f
    private val testTop get() = y + height - testStripHeight
    private val listH get() = testTop - 6f - listTop
    private val plusX get() = x + width - windowPadding - plusSize

    init {
        refreshMatches()
    }

    override fun drawContent(context: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val mx = mouseX.toFloat()
        val my = mouseY.toFloat()

        context.drawString("&7${patterns.size} ${if (patterns.size == 1) "rule" else "rules"}", x + windowPadding, y + 10f)
        drawAddBar(context, mx, my)
        drawRules(context, mx, my)
        drawTestStrip(context, mx, my)
    }

    private fun drawAddBar(ctx: GuiGraphicsExtractor, mx: Float, my: Float) {
        addInput.x = x + windowPadding
        addInput.y = addY
        addInput.width = plusX - 4f - addInput.x
        addInput.height = inputHeight
        drawInput(ctx, addInput, draft, "Type a regex", draftInvalid, mx, my)
        if (draftMatches) ctx.drawRect(addInput.x, addInput.y, 2f, addInput.height, Color(85, 255, 85))

        val canAdd = draft.isNotBlank() && draftNotice == null
        val plusHovered = canAdd && isOverPlus(mx, my)
        ctx.drawRect(plusX, addY, plusSize, plusSize, if (plusHovered) Style.accentColor.withAlpha(200) else Color(255, 255, 255, 18))
        ctx.drawCenteredString(if (canAdd) "+" else "&8+", plusX + plusSize / 2, addY + 5f)

        val notice = draftNotice ?: when {
            draftRegex == null || testLine.isBlank() -> null
            draftMatches -> "&a✔"
            else -> "&7✖ does not"
        }?.plus(" match the test message")

        notice?.let { ctx.drawString(it.fitTo(width - windowPadding * 2), x + windowPadding, addY + inputHeight + 3f) }
    }

    private fun drawRules(ctx: GuiGraphicsExtractor, mx: Float, my: Float) {
        scroll.update(patterns.size * cardStep - 3f, listH)
        scroll.mouseDragged(my)

        ctx.scissor(listX, listTop, listW, listH)

        if (patterns.isEmpty()) {
            ctx.drawCenteredString("&8No rules yet.", listX + listW / 2, listTop + listH / 2 - 10f)
            ctx.drawCenteredString("&8Chat lines matching a rule get hidden.", listX + listW / 2, listTop + listH / 2 + 2f)
        }

        val start = max(0, (scroll.value / cardStep).toInt())
        val end = min(patterns.size, start + ceil(listH / cardStep).toInt() + 1)
        val inList = mx >= listX && mx <= listX + listW && my >= listTop && my <= listTop + listH

        for (index in start until end) {
            val cardY = cardY(index)
            val hovered = inList && index != editIndex && my >= cardY && my <= cardY + cardHeight
            val matched = matches[index]

            ctx.drawRect(listX, cardY, listW, cardHeight, Color(255, 255, 255, if (hovered) 24 else 10))
            ctx.drawRect(listX, cardY, 2f, cardHeight, if (matched) Color(85, 255, 85) else Color(255, 255, 255, 40))

            val input = editInput
            if (index == editIndex && input != null) {
                positionEditInput(input, cardY)
                drawInput(ctx, input, editText, "", editInvalid, mx, my)
                continue
            }

            val textColor = if (matched) Color.WHITE else Color(190, 190, 190)
            ctx.drawString(patterns[index].fitTo(listW - 12f - deleteWidth), listX + 8f, cardY + 6f, textColor)

            val iconX = listX + listW - deleteWidth
            if (hovered) {
                val overDelete = mx >= iconX
                ctx.drawCenteredString("✕", iconX + deleteWidth / 2, cardY + 6f, if (overDelete) Color.RED else Color.GRAY)
            }
            else if (matched) ctx.drawCenteredString("&a✔", iconX + deleteWidth / 2, cardY + 6f)
        }

        ctx.disableScissor()

        scroll.drawScrollbar(ctx, x + width - windowPadding - 2f, listTop, 2f, listH, mx, my)
    }

    private fun drawTestStrip(ctx: GuiGraphicsExtractor, mx: Float, my: Float) {
        ctx.drawRect(x, testTop, width, 1f, Color(255, 255, 255, 20))
        ctx.drawRect(x, testTop + 1f, width, testStripHeight - 1f, Color(0, 0, 0, 60))
        ctx.drawString("&7Test message", x + windowPadding, testTop + 7f)

        val hits = matches.count { it }
        val verdict = when {
            testMessage.isBlank() -> null
            hits == 0 -> "&7Not hidden"
            else -> "&aHidden by $hits ${if (hits == 1) "rule" else "rules"}"
        }

        verdict?.let { ctx.drawString(it, x + width - windowPadding - it.width(), testTop + 7f) }

        testInput.x = x + windowPadding
        testInput.y = testTop + 20f
        testInput.width = width - windowPadding * 2
        testInput.height = inputHeight
        drawInput(ctx, testInput, testMessage, "[NPC] Someone: hello there", false, mx, my)
    }

    private fun drawInput(ctx: GuiGraphicsExtractor, handler: TextInputHandler, text: String, placeholder: String, invalid: Boolean, mx: Float, my: Float) {
        ctx.drawRect(handler.x, handler.y, handler.width, handler.height, Color(8, 8, 8, 220))
        val borderColor = when {
            invalid -> Color(255, 85, 85)
            handler.listening -> Style.accentColor
            else -> Color(255, 255, 255, 30)
        }
        ctx.drawBorder(handler.x, handler.y, handler.width, handler.height, borderColor)

        if (text.isEmpty() && ! handler.listening) ctx.drawString("&8${placeholder.fitTo(handler.width - 8f)}", handler.x + 4f, handler.y + 5f)
        else handler.draw(ctx, mx, my)
    }

    override fun onMouseClicked(mouseX: Float, mouseY: Float, button: Int) {
        if (button == InputConstants.MOUSE_BUTTON_LEFT && scroll.mouseClicked(mouseX, mouseY)) return

        val event = MouseButtonEvent(mouseX.toDouble(), mouseY.toDouble(), MouseButtonInfo(button, 0))
        if (editInput?.mouseClicked(mouseX, mouseY, event) == true) return
        commitEdit()

        if (addInput.mouseClicked(mouseX, mouseY, event) or testInput.mouseClicked(mouseX, mouseY, event)) return
        if (button != InputConstants.MOUSE_BUTTON_LEFT) return

        if (isOverPlus(mouseX, mouseY)) {
            if (submitDraft()) Style.playClickSound(1f)
            return
        }

        val index = cardAt(mouseX, mouseY) ?: return
        if (mouseX >= listX + listW - deleteWidth) {
            patterns.removeAt(index)
            compiled.removeAt(index)
            refreshMatches()
            refreshDraftNotice()
            return Style.playClickSound(1f)
        }

        startEdit(index, mouseX, mouseY, event)
    }

    override fun onMouseReleased(button: Int) {
        scroll.mouseReleased()
        addInput.mouseReleased()
        testInput.mouseReleased()
        editInput?.mouseReleased()
    }

    override fun mouseScrolled(mouseX: Int, mouseY: Int, delta: Double): Boolean {
        if (! contains(mouseX.toFloat(), mouseY.toFloat())) return false
        scroll.scroll((delta * cardStep * 2).toFloat())
        return true
    }

    override fun keyPressed(keyCode: Int, scanCode: Int, modifiers: Int): Boolean {
        val event = KeyEvent(keyCode, scanCode, modifiers)

        editInput?.let {
            when (keyCode) {
                InputConstants.KEY_RETURN -> commitEdit()
                InputConstants.KEY_ESCAPE -> cancelEdit()
                else -> return it.keyPressed(event)
            }
            return true
        }

        return addInput.keyPressed(event) || testInput.keyPressed(event)
    }

    override fun charTyped(codePoint: Char): Boolean {
        val event = CharacterEvent(codePoint.code)
        editInput?.let { return it.keyTyped(event) }
        return addInput.keyTyped(event) || testInput.keyTyped(event)
    }

    override fun clearFocus() {
        commitEdit()
        addInput.resetState()
        testInput.resetState()
    }

    override fun onClose() = ChatFeatures.customHiders.set(compiled.toMutableList())

    private fun createAddInput() = TextInputHandler(::draft) {
        draft = it
        refreshDraftNotice()
    }

    private fun submitDraft(): Boolean {
        val pattern = draft.trim()
        if (pattern.isEmpty() || draftNotice != null) return false

        patterns.add(pattern)
        compiled.add(Regex(pattern))
        refreshMatches()

        addInput.resetState()
        draft = ""
        addInput = createAddInput()
        refreshDraftNotice()
        scroll.scrollTo(patterns.size * cardStep)
        return true
    }

    private fun refreshDraftNotice() {
        val pattern = draft.trim()
        val result = runCatching { Regex(pattern) }
        val error = (result.exceptionOrNull() as? PatternSyntaxException)?.description
        draftRegex = result.getOrNull()?.takeIf { pattern.isNotEmpty() }
        refreshDraftMatch()
        draftInvalid = error != null
        draftNotice = when {
            error != null -> "&cInvalid regex: $error"
            pattern.isNotEmpty() && pattern in patterns -> "&eAlready in the list"
            else -> null
        }
    }

    private fun startEdit(index: Int, mouseX: Float, mouseY: Float, event: MouseButtonEvent) {
        editIndex = index
        editText = patterns[index]
        editInvalid = false
        editInput = TextInputHandler({ editText }, {
            editText = it
            editInvalid = syntaxError(it.trim()) != null
        }).also {
            positionEditInput(it, cardY(index))
            it.mouseClicked(mouseX, mouseY, event)
        }
    }

    private fun commitEdit() {
        val index = editIndex
        if (editInput == null) return
        cancelEdit()

        val pattern = editText.trim()
        if (pattern.isEmpty() || pattern in patterns || syntaxError(pattern) != null) return

        patterns[index] = pattern
        compiled[index] = Regex(pattern)
        refreshMatches()
        refreshDraftNotice()
    }

    private fun cancelEdit() {
        editInput?.resetState()
        editInput = null
        editIndex = - 1
    }

    private fun refreshMatches() {
        matches = BooleanArray(compiled.size) { testLine.isNotBlank() && compiled[it].matches(testLine) }
        refreshDraftMatch()
    }

    private fun refreshDraftMatch() {
        draftMatches = testLine.isNotBlank() && draftRegex?.matches(testLine) == true
    }

    private fun positionEditInput(input: TextInputHandler, cardY: Float) {
        input.x = listX + 4f
        input.y = cardY + 1f
        input.width = listW - 5f
        input.height = cardHeight - 2f
    }

    private fun cardY(index: Int) = listTop - scroll.value + index * cardStep

    private fun cardAt(mouseX: Float, mouseY: Float): Int? {
        if (mouseX < listX || mouseX > listX + listW || mouseY < listTop || mouseY > listTop + listH) return null
        val index = ((mouseY - listTop + scroll.value) / cardStep).toInt()
        if (index !in patterns.indices) return null
        if (mouseY > cardY(index) + cardHeight) return null
        return index
    }

    private fun isOverPlus(mouseX: Float, mouseY: Float) = mouseX >= plusX && mouseX <= plusX + plusSize && mouseY >= addY && mouseY <= addY + plusSize

    private fun syntaxError(pattern: String) = (runCatching { Regex(pattern) }.exceptionOrNull() as? PatternSyntaxException)?.description

    private fun String.fitTo(maxWidth: Float): String {
        if (width() <= maxWidth) return this
        return mc.font.plainSubstrByWidth(this, (maxWidth - "...".width()).toInt().coerceAtLeast(0)) + "..."
    }
}