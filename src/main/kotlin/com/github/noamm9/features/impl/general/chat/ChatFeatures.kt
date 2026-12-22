package com.github.noamm9.features.impl.general.chat

import com.github.noamm9.NoammAddons
import com.github.noamm9.config.PogObject
import com.github.noamm9.config.types.ButtonSetting
import com.github.noamm9.config.types.ToggleSetting
import com.github.noamm9.event.impl.*
import com.github.noamm9.features.Feature
import com.github.noamm9.init.DataDownloader
import com.github.noamm9.interfaces.IChatComponent
import com.github.noamm9.ui.clickgui.ClickGuiScreen
import com.github.noamm9.ui.notification.NotificationManager
import com.github.noamm9.utils.*
import com.github.noamm9.utils.ChatUtils.removeFormatting
import com.github.noamm9.utils.Utils.send
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.ChatFormatting
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.multiplayer.chat.GuiMessage
import net.minecraft.network.chat.*
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket

object ChatFeatures: Feature(jsonName = "Chat", description = "Useful tweaks for the chat such as Ctrl + Click to copy messages.") {
    private val ctrlClickToCopy by ToggleSetting("Ctrl Click to Copy", true).withDescription("Ctrl + Left Click a message to copy it to your clipboard.")
    private val removeUselessMessages by ToggleSetting("Remove useless messages", true).withDescription("Removes a lot of useless messages from the chat.")
    private val editChatHiders by ButtonSetting("Edit Chat Hiders") {
        (mc.gui.screen() as? ClickGuiScreen)?.openWindow(ChatHiderWindow(this))
    }.withDescription("Hide chat messages that match your own regexes.").showIf { removeUselessMessages.value }
    private val explosiveShotDamage by ToggleSetting("Explosive Shot Damage", true).withDescription("Shows the damage per enemy dealt by your Explosive Shot.")
    private val chatEmoji by ToggleSetting("Chat Emoji", true).withDescription("Lets you use [MVP++] emojis in chat")

    //#if CHEAT
    private val autoDialogue by ToggleSetting("Auto dialogue").withDescription("Automatically continues dialogues with NPCs.")

    private val manualDialogueOptions = setOf(
        "[buy tip]",
        "[trade]",
        "[deal.]",
        "[give materials]",
        "[enter time chamber]",
        "[start contest]",
        "[leave]",
        "[the high level]",
        "[❈]" // Geo's gemstone quiz
    )
    //#endif

    private val uselessMessages by lazy { DataDownloader.loadJson<List<String>>("uselessMessages.json").map(::Regex) }
    val customHiders = PogObject("customHiders", mutableListOf<Regex>())

    private val explosiveShotRegex = Regex("^Your Explosive Shot hit (\\d+) (enemy|enemies) for ([\\d,.]+) damage\\.$") // https://regex101.com/r/xsBn8E/1
    private var lastMessageBlank = false

    override fun init() {
        register<MouseClickEvent> {
            if (! ctrlClickToCopy.value) return@register
            if (mc.gui.screen() !is ChatScreen) return@register
            if (event.button != InputConstants.MOUSE_BUTTON_LEFT) return@register
            if (event.action != InputConstants.PRESS) return@register
            if (! mc.hasControlDown()) return@register
            val message = getHoveredMsg().takeUnless(String::isBlank) ?: return@register

            NotificationManager.push("Message copied to clipboard", message)
            mc.keyboardHandler.clipboard = message
            event.isCanceled = true
        }

        register<ChatMessageEvent> {
            if (! explosiveShotDamage.value) return@register
            val (sHits, _, fDamage) = explosiveShotRegex.find(event.unformattedText)?.destructured ?: return@register
            val hits = sHits.toIntOrNull() ?: return@register
            val totalDamage = fDamage.replace(",", "").toDoubleOrNull() ?: return@register
            val damagePerEntity = if (hits > 0) totalDamage / hits else totalDamage
            ChatUtils.modMessage("&aExplosive shot did &e${NumbersUtils.format(damagePerEntity.toLong())}&a damage per enemy.")
        }

        register<MessageSentEvent> {
            if (! chatEmoji.value) return@register
            event.message = escapedKeys.replace(event.message) { emotes[it.value] ?: it.value }
        }

        register<PrintMessageEvent> {
            if (! removeUselessMessages.value) return@register
            val msg = event.unformattedText

            if (msg.isBlank()) {
                if (lastMessageBlank) event.cancel()
                else ::lastMessageBlank.set(true)
                return@register
            }

            if (uselessMessages.any { it.matches(msg) } || customHiders.get().any { it.matches(msg) }) return@register event.cancel()

            lastMessageBlank = false
        }

        //#if CHEAT
        /**
         * modified quoi (GPL-3.0, used with permission)
         * copyright (c) 2026, jcnlk
         * original: https://github.com/jcnlk/quoi/blob/f0358c4d0ccbaff37277426c60dcf3b47a00e2de/src/main/kotlin/quoi/module/impl/general/chat/impl/AutoDialogue.kt
         */
        register<ChatMessageEvent> {
            if (! autoDialogue.value) return@register
            if (! event.unformattedText.startsWith("Select an option: ")) return@register
            if (event.unformattedText.containsOneOf("[BARBARIANS] [MAGES]", "🡺")) return@register

            val options = event.component.siblings.filter { it.style.clickEvent is ClickEvent.Custom }
            val first = options.getOrNull(0)?.string?.removeFormatting()?.trim()?.lowercase().orEmpty()
            val second = options.getOrNull(1)?.string?.removeFormatting()?.trim()?.lowercase().orEmpty()
            val index = when {
                "here to cause trouble" in first -> if (second == "[i have a letter of recommendation]") 1 else return@register
                first == "[no]" && second == "[yes]" -> 1
                first == "[chocolate?]" && second == "[caramel?]" -> 1
                first == "[30]" && second == "[40]" -> 1
                first == "[3]" && second == "[4]" -> return@register
                first == "[5,000]" && second == "[26,000]" -> return@register
                first.startsWithOneOf("[they go from 0 to ", "[from first to last they are ", "[teleport ") -> return@register
                first in manualDialogueOptions || (first == "[yes]" && second == "[no]") -> return@register
                else -> 0
            }

            val click = options.getOrNull(index)?.style?.clickEvent as? ClickEvent.Custom ?: return@register
            ServerboundCustomClickActionPacket(click.id, click.payload).send()
        }
        //#endif
    }

    private fun getHoveredMsg(): String {
        val chatHud = (mc.gui.hud.chat as? IChatComponent) ?: return ""
        val i = chatHud.getLineIndex().takeUnless { it < 0 || it >= chatHud.visibleMessages.size } ?: return ""

        val lines = ArrayList<GuiMessage.Line>()
        val builder = StringBuilder()

        for (j in i.toInt() + 1 until chatHud.visibleMessages.size) {
            val line = chatHud.visibleMessages[j]
            if (line.endOfEntry()) break
            lines.add(0, line)
        }

        for (j in i.toInt() downTo 0) {
            val line = chatHud.visibleMessages[j]
            lines.add(line)
            if (line.endOfEntry()) break
        }

        for (line in lines) {
            var lastStyle: Style? = null
            line.content().accept { _, style, codePoint ->
                if (style != lastStyle) {
                    style.color?.let { textColor ->
                        ChatFormatting.entries.firstOrNull { TextColor.fromLegacyFormat(it)?.value == textColor.value }?.let {
                            builder.append(it)
                        }
                    }

                    if (style.isBold) builder.append(ChatFormatting.BOLD)
                    if (style.isItalic) builder.append(ChatFormatting.ITALIC)
                    if (style.isUnderlined) builder.append(ChatFormatting.UNDERLINE)
                    if (style.isStrikethrough) builder.append(ChatFormatting.STRIKETHROUGH)
                    if (style.isObfuscated) builder.append(ChatFormatting.OBFUSCATED)
                    lastStyle = style
                }
                builder.appendCodePoint(codePoint)
                true
            }
        }

        val text = builder.toString()
        return if ("chat" in NoammAddons.debugFlags) text else text.removeFormatting()
    }

    private val escapedKeys by lazy { emotes.keys.joinToString("|", transform = Regex::escape).toRegex() }
    private val emotes = mapOf(
        "<3" to "❤",
        "h/" to "ヽ(^◇^*)/",
        "o/" to "( ﾟ◡ﾟ)/",
        ":star:" to "✮",
        ":yes:" to "✔",
        ":no:" to "✖",
        ":java:" to "☕",
        ":arrow:" to "➜",
        ":shrug:" to "¯\\_(ツ)_/¯",
        ":tableflip:" to "(╯°□°）╯︵ ┻━┻",
        ":totem:" to "☉_☉",
        ":typing:" to "✎...",
        ":maths:" to "√(π+x)=L",
        ":snail:" to "@'-'",
        ":thinking:" to "(0.o?)",
        ":gimme:" to "༼つ◕_◕༽つ",
        ":wizard:" to "('-')⊃━☆ﾟ.*･｡ﾟ",
        ":pvp:" to "⚔",
        ":peace:" to "✌",
        ":puffer:" to "<('O')>",
        ":yey:" to "ヽ (◕◡◕) ﾉ",
        ":cat:" to "= ＾● ⋏ ●＾ =",
        ":dab:" to "<o/",
        ":dj:" to "ヽ(⌐■_■)ノ♬",
        ":snow:" to "☃",
        ":sloth:" to "(・⊝・)",
        ":cute:" to "(✿◠‿◠)",
        ":dog:" to "(ᵔᴥᵔ)",
        ":sob:" to ".ᐟ(つ╥﹏╥)つ",
        ":joy:" to "৻(≧ᗜ≦৻)",
        ":skull:" to "☠"
    )
}