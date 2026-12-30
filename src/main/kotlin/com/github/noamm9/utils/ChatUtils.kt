package com.github.noamm9.utils

import com.github.noamm9.NoammAddons
import com.github.noamm9.NoammAddons.mc
import com.github.noamm9.NoammAddons.scope
import com.github.noamm9.event.EventBus
import com.github.noamm9.event.EventBus.register
import com.github.noamm9.event.impl.PacketEvent
import com.github.noamm9.event.impl.RenderOverlayEvent
import com.github.noamm9.init.types.ISelfInit
import com.github.noamm9.utils.render.Render2D.drawCenteredString
import kotlinx.coroutines.*
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.*
import net.minecraft.network.protocol.game.*
import java.util.*
import java.util.concurrent.*
import java.util.concurrent.atomic.*
import kotlin.coroutines.resume
import kotlin.math.roundToInt

object ChatUtils: ISelfInit {
    private val queue = ConcurrentLinkedQueue<Pair<String, Long>>()
    private val isProcessing = AtomicBoolean(false)
    @Volatile private var lastSentTime = 0L

    override fun init() {
        register<PacketEvent.Sent> {
            if (event.packet !is ServerboundChatPacket &&
                event.packet !is ServerboundChatCommandPacket &&
                event.packet !is ServerboundChatCommandSignedPacket
            ) return@register

            lastSentTime = System.currentTimeMillis()
        }
    }

    private fun process() {
        if (! isProcessing.compareAndSet(false, true)) return
        scope.launch {
            while (isActive && queue.isNotEmpty()) {
                var (str, time) = queue.poll() ?: break
                str = str.removeFormatting()

                val waitTime = time - (System.currentTimeMillis() - lastSentTime)
                if (waitTime > 0) delay(waitTime)

                suspendCancellableCoroutine { cont ->
                    mc.execute {
                        val player = mc.player
                        if (player != null) {
                            if (str.startsWith("/")) player.connection.sendCommand(str.removePrefix("/"))
                            else player.connection.sendChat(str)
                        }
                        lastSentTime = System.currentTimeMillis()
                        cont.resume(Unit)
                    }
                }
            }
        }.invokeOnCompletion {
            isProcessing.set(false)
            if (queue.isNotEmpty()) process()
        }
    }

    fun sendMessage(message: String, ms: Long = 300L) {
        queue.add(message to ms)
        process()
    }

    fun sendCommand(command: String, ms: Long = 300L) {
        queue.add("/" + command.removePrefix("/") to ms)
        process()
    }

    fun String.removeFormatting(): String {
        if (isEmpty()) return this

        val len = length
        val out = CharArray(len)
        var outPos = 0
        var i = 0

        while (i < len) {
            val c = this[i]

            if ((c == '§' || c == '&') && i + 1 < len) {
                val next = this[i + 1]

                if ((next == 'x' || next == 'X') && i + 7 < len) {
                    val end = i + 7
                    var k = i + 2
                    while (k <= end) {
                        val h = this[k]
                        if (h !in '0' .. '9' && h !in 'a' .. 'f' && h !in 'A' .. 'F') break
                        k ++
                    }
                    if (k > end) {
                        i += 8
                        continue
                    }
                }

                if (next in '0' .. '9'
                    || next in 'a' .. 'f' || next in 'A' .. 'F'
                    || next in 'k' .. 'o' || next in 'K' .. 'O'
                    || next == 'r' || next == 'R'
                ) {
                    i += 2
                    continue
                }
            }

            out[outPos ++] = c
            i ++
        }

        return if (outPos == len) this else String(out, 0, outPos)
    }

    fun modMessage(msg: Any?) = chat(NoammAddons.PREFIX.copy().append(" $msg".toComponent()))

    fun debug(flag: String, msg: Any?) {
        if (NoammAddons.debugFlags.contains(flag)) modMessage(msg)
    }

    fun sendPartyMessage(msg: Any?) {
        if (! PartyUtils.isInParty) return
        if (PartyUtils.partySize <= 1) return
        sendMessage("/pc $msg")
    }

    fun chat(msg: Any?) = chat(Component.literal(msg.toString().addColor()))
    fun chat(comp: Component) = mc.execute { if (mc.player != null) mc.gui.hud.chat.addClientSystemMessage(comp) }

    fun String.addColor() = replace("&", "§")

    private fun String.parseHex(start: Int): Int {
        if (start + 6 > length) return - 1
        var rgb = 0
        for (i in start until start + 6) {
            val digit = Character.digit(this[i], 16).takeIf { it >= 0 } ?: return - 1
            rgb = (rgb shl 4) or digit
        }
        return rgb
    }

    fun String.toComponent(): MutableComponent {
        val result = Component.empty()
        val text = StringBuilder()
        var style = Style.EMPTY
        var i = 0

        fun flush() {
            if (text.isEmpty()) return
            result.append(Component.literal(text.toString()).setStyle(style))
            text.clear()
        }

        while (i < length) {
            val c = this[i]
            if ((c == '&' || c == '§') && i + 1 < length) {
                val code = this[i + 1]
                val rgb = if (code == 'x' || code == 'X') parseHex(i + 2) else - 1
                if (rgb >= 0) {
                    flush()
                    style = Style.EMPTY.withColor(rgb)
                    i += 8
                    continue
                }
                val formatting = ChatFormatting.getByCode(code)
                if (formatting != null) {
                    flush()
                    style = if (formatting == ChatFormatting.RESET) Style.EMPTY else style.applyLegacyFormat(formatting)
                    i += 2
                    continue
                }
                if (c == '§') {
                    i += 2
                    continue
                }
            }
            text.append(c)
            i ++
        }

        flush()
        return result
    }

    val Component.unformattedText get() = string.removeFormatting()
    val Component.formattedText get() = formatted(this)
    private val legacyColors = ChatFormatting.entries.mapNotNull { format ->
        TextColor.fromLegacyFormat(format)?.let { it.value to format }
    }.toMap()

    private val formatted = fun(comp: Component): String {
        val sb = StringBuilder()

        comp.visit({ style, string ->
            style.color?.let { legacyColors[it.value] }?.let { sb.append(it) }
            if (style.isBold) sb.append(ChatFormatting.BOLD)
            if (style.isItalic) sb.append(ChatFormatting.ITALIC)
            if (style.isUnderlined) sb.append(ChatFormatting.UNDERLINE)
            if (style.isStrikethrough) sb.append(ChatFormatting.STRIKETHROUGH)
            if (style.isObfuscated) sb.append(ChatFormatting.OBFUSCATED)

            sb.append(string)

            Optional.empty<String>()
        }, Style.EMPTY)

        return sb.toString()
    }

    private var title = ""
    private var subtitle = ""
    private var titleScale = 1f

    fun showTitle(title: Any? = "", subtitle: Any? = "", ticks: Int = 40, scale: Float = 1f) {
        this.title = title.toString()
        this.subtitle = subtitle.toString()
        this.titleScale = scale
        ThreadUtils.scheduledTask(ticks, titleRenderer::unregister)
        titleRenderer.register()
    }

    fun clickableChat(message: String, prefix: Boolean = false, command: String? = null, hover: String? = null, copy: String? = null) {
        if (mc.player == null) return
        val mainComponent = Component.literal(message.addColor())
        var style = Style.EMPTY

        if (hover != null) style = style.withHoverEvent(HoverEvent.ShowText(Component.literal(hover.addColor())))
        if (command != null) style = style.withClickEvent(ClickEvent.RunCommand(command))
        else if (copy != null) style = style.withClickEvent(ClickEvent.CopyToClipboard(copy))

        mainComponent.style = style

        ChatUtils.chat(if (prefix) NoammAddons.PREFIX.copy().append(" ").append(mainComponent) else mainComponent)
    }

    private val titleRenderer = EventBus.listener<RenderOverlayEvent> {
        val x = mc.window.guiScaledWidth / 2f
        val height = mc.window.guiScaledHeight
        val y = height / 2f - (height * 0.056 * titleScale).roundToInt()

        event.context.drawCenteredString(title, x, y, scale = 2.5 * titleScale)
        event.context.drawCenteredString(subtitle, x, y + (height / 15.42f * titleScale).roundToInt(), scale = 1.5 * titleScale)
    }
}