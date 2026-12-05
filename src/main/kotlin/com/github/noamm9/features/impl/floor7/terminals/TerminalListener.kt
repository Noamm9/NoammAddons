package com.github.noamm9.features.impl.floor7.terminals

import com.github.noamm9.NoammAddons.logger
import com.github.noamm9.NoammAddons.mc
import com.github.noamm9.event.EventBus
import com.github.noamm9.event.impl.*
import com.github.noamm9.features.impl.floor7.terminals.impl.MelodyTerminal
import com.github.noamm9.features.impl.floor7.terminals.impl.Terminal
import com.github.noamm9.init.types.ISelfInit
import com.github.noamm9.ui.notification.NotificationManager
import com.github.noamm9.utils.ChatUtils
import com.github.noamm9.utils.ChatUtils.unformattedText
import com.github.noamm9.utils.ThreadUtils
import com.github.noamm9.utils.dungeons.DungeonListener
import com.github.noamm9.utils.location.LocationUtils
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.protocol.game.*
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

object TerminalListener: ISelfInit {
    var interactCooldown = 0

    @JvmField var inTerm = false
    var currentHandler: Terminal? = null
    var initialOpenTick = 0L
    var initialOpenTime = 0L
    var fcDelay = 0

    var currentTitle = ""
    var lastWindowId = - 1
    var currentItems = mutableMapOf<Int, ItemStack>()

    val clickedSlots = mutableListOf<TerminalClick>()
    var lastClick: Long? = null

    override fun init() {
        EventBus.register<ContainerFullyOpenedEvent> {
            if (LocationUtils.F7Phase != 3) return@register
            val handler = Terminal.fromTitle(event.title.string) ?: return@register reset()
            if (event.slotCount != handler.slotCount) return@register onUnknownLayout(handler, "'${event.title.string}' opened with ${event.slotCount} slots, expected ${handler.slotCount}", event.items)
            if (! handler.isValidLayout(event.items)) return@register onUnknownLayout(handler, "'${event.title.string}' failed the layout check on open", event.items)
            if (inTerm) reset()

            inTerm = true
            initialOpenTick = DungeonListener.currentTime
            initialOpenTime = System.currentTimeMillis()
            fcDelay = TerminalSolver.fcDelay.random()
            currentTitle = event.title.string
            lastWindowId = event.windowId
            currentItems.clear()
            currentItems.putAll(event.items)
            clickedSlots.clear()
            currentHandler = handler

            if (handler is MelodyTerminal) currentItems.forEach { (slot, stack) ->
                handler.solve(currentItems, currentTitle, slot, stack)
            }
            else handler.solve(currentItems, currentTitle, 0, ItemStack.EMPTY)

            EventBus.post(TerminalEvent.Open(handler))
        }

        EventBus.register<MainThreadPacketReceivedEvent.Post> {
            when (val packet = event.packet) {
                is ClientboundContainerSetSlotPacket -> {
                    if (! inTerm || packet.containerId != lastWindowId) return@register
                    val container = mc.player?.containerMenu ?: return@register
                    val handler = currentHandler ?: return@register
                    if (packet.slot !in 0 until handler.slotCount) return@register
                    // the server handles clicks in order, so pending clicks sent before the confirmed one were dropped
                    val confirmed = clickedSlots.indexOfFirst { it.slotId == packet.slot }
                    if (confirmed > 0) log(handler, "server dropped clicks on slots ${clickedSlots.take(confirmed).map { it.slotId }}")
                    if (confirmed == - 1 && handler !is MelodyTerminal) {
                        log(handler, "server changed slot ${packet.slot} without a click: ${currentItems[packet.slot]?.describe()} -> ${packet.item.describe()}")
                    }
                    if (confirmed != - 1) clickedSlots.subList(0, confirmed + 1).clear()
                    if (packet.item.`is`(Items.STAINED_GLASS_PANE.black())) return@register

                    handler.sync(container, packet.slot, packet.item)
                    if (! handler.isValidLayout(currentItems)) return@register onUnknownLayout(handler, "failed the layout check after slot ${packet.slot} changed", currentItems)

                    if (handler !is MelodyTerminal) for (slot in clickedSlots) handler.predict(slot)
                    EventBus.post(TerminalEvent.SlotUpdate(handler, packet))
                    ChatUtils.debug("terminal", "slot updated: ${packet.slot}")
                }

                is ClientboundContainerClosePacket -> if (inTerm) ThreadUtils.scheduledTask(1, ::reset)
            }
        }

        EventBus.register<PacketEvent.Sent> {
            fun hit(id: Int) {
                val entity = mc.level?.getEntity(id) as? ArmorStand ?: return
                if (entity.displayName.unformattedText != "Inactive Terminal") return

                if (interactCooldown > 0 || lastWindowId != - 1) event.isCanceled = true else interactCooldown = 15
            }

            when (event.packet) {
                is ServerboundContainerClickPacket -> {
                    if (! inTerm) return@register
                    if (currentHandler is MelodyTerminal) return@register
                    lastClick = System.currentTimeMillis()
                }

                is ServerboundInteractPacket -> hit(event.packet.entityId)
                is ServerboundAttackPacket -> hit(event.packet.entityId)
                is ServerboundContainerClosePacket -> if (inTerm) reset()
            }
        }

        EventBus.register<TickEvent.Server> {
            if (interactCooldown > 0) interactCooldown --

            val click = lastClick ?: return@register
            val handler = currentHandler ?: return@register
            val container = mc.player?.containerMenu ?: return@register
            if (System.currentTimeMillis() - click < TerminalSolver.breakTimeout.value) return@register
            ChatUtils.debug("terminal", "TERMINAL BROKE!!!!!!!")
            if (clickedSlots.isNotEmpty()) log(handler, "clicks on slots ${clickedSlots.map { it.slotId }} were never confirmed")

            handler.sync(container)

            clickedSlots.clear()
            lastClick = System.currentTimeMillis()
        }

        EventBus.register<WorldChangeEvent> { reset() }
    }

    fun checkFcDelay() = DungeonListener.currentTime - initialOpenTick < (fcDelay / 50) || System.currentTimeMillis() - initialOpenTime < fcDelay

    private fun Terminal.sync(container: AbstractContainerMenu, slotId: Int = 0, stack: ItemStack = ItemStack.EMPTY) {
        val items = container.items
        items.subList(0, minOf(items.size, slotCount)).forEachIndexed { index, stack ->
            currentItems[index] = stack
        }

        solve(currentItems, currentTitle, slotId, stack)

        EventBus.post(TerminalEvent.Break(this))
    }

    private fun onUnknownLayout(handler: Terminal, reason: String, items: Map<Int, ItemStack>) {
        log(handler, reason)
        items.toSortedMap().forEach { (slot, stack) ->
            if (stack.`is`(Items.STAINED_GLASS_PANE.black())) return@forEach
            logger.warn("[Terminals]   $slot: ${stack.describe()}")
        }

        NotificationManager.push("Terminals", "&cUnrecognized ${handler.displayName} layout, solve it manually.")
        ChatUtils.modMessage("&cUnrecognized ${handler.displayName} layout, solve it manually.")
        reset()
    }

    private fun log(handler: Terminal, message: String) = logger.warn("[Terminals] ${handler.displayName}: $message")
    private fun ItemStack.describe() = "${BuiltInRegistries.ITEM.getKey(item)} x$count '${hoverName.string}' $componentsPatch"

    private fun reset() {
        inTerm = false
        currentHandler = null
        currentTitle = ""
        currentItems.clear()
        clickedSlots.clear()
        lastWindowId = - 1
        lastClick = null
        initialOpenTick = 0
        initialOpenTime = 0
        fcDelay = 0

        Terminal.all.forEach(Terminal::reset)
        EventBus.post(TerminalEvent.Close)
    }
}