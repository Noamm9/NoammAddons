package com.github.noamm9.features.impl.general

import com.github.noamm9.commands.CommandBuilder
import com.github.noamm9.config.PogObject
import com.github.noamm9.config.types.KeybindSetting
import com.github.noamm9.config.types.ToggleSetting
import com.github.noamm9.event.impl.ContainerEvent
import com.github.noamm9.event.impl.KeyboardEvent
import com.github.noamm9.features.Feature
import com.github.noamm9.init.types.ICommandProvider
import com.github.noamm9.mixin.IAbstractContainerScreen
import com.github.noamm9.ui.notification.NotificationManager
import com.github.noamm9.utils.*
import com.github.noamm9.utils.ChatUtils.formattedText
import com.github.noamm9.utils.ChatUtils.unformattedText
import com.github.noamm9.utils.dungeons.DungeonListener
import com.github.noamm9.utils.items.ItemUtils.customData
import com.github.noamm9.utils.items.ItemUtils.itemUUID
import com.github.noamm9.utils.items.ItemUtils.lore
import com.github.noamm9.utils.items.ItemUtils.skyblockId
import com.github.noamm9.utils.location.LocationUtils
import com.github.noamm9.utils.render.Render2D.drawString
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import kotlin.jvm.optionals.getOrDefault

object ProtectItem: Feature("Prevents dropping or selling important items via /protectitem or keybind."), ICommandProvider {
    private var data = PogObject("item_protection", object {
        val uuids = mutableSetOf<String>()
        val ids = mutableSetOf<String>()
    })

    private val protectNotification by ToggleSetting("Protect Notification", true).withDescription("Shows a notification on the bottom right side of the screen when the feature saved your item")
    private val protectBind by KeybindSetting("Protect Key", InputConstants.KEY_L).section("Keybind").withDescription("Press while hovering an item in an inventory to protect/unprotect it via UUID.")
    private val showProtected by ToggleSetting("Show Protected Items").withDescription("Shows protected items in container GUIs with a small indicator.")
    private val showLore by ToggleSetting("Show Lore Text", true).withDescription("Adds an \"Item Protected\" line to the tooltip of protected items.")
    private val protectUUID by ToggleSetting("Protect UUID", true)
    private val protectID by ToggleSetting("Protect Skyblock ID", true)
    private val protectStarred by ToggleSetting("Protect Starred", true)
    private val protectRarity by ToggleSetting("Protect Recombobulated", true)

    override fun init() {
        register<ContainerEvent.SlotClick> {
            if (! enabled) return@register
            val menu = player.containerMenu

            val stack = when (event.slotId) {
                - 999 -> menu.carried
                in menu.slots.indices -> menu.slots[event.slotId].item
                else -> ItemStack.EMPTY
            }

            if (stack.isEmpty) return@register

            if (isSalvageMenu(event.screen, stack)) {
                val protectedStack = menu.slots.filter { it.index < (menu as ChestMenu).rowCount * 9 }.firstOrNull { slot ->
                    getProtectType(slot.item).let { it != ProtectType.None && it != ProtectType.HypixelBullshit }
                }?.item ?: return@register

                event.isCanceled = true
                if (protectNotification.value) NotificationManager.push(
                    "Salvage Blocked", "${protectedStack.hoverName.formattedText} §fis protected!", 2500L
                )

                return@register
            }

            val type = getProtectType(stack).takeUnless { it == ProtectType.None } ?: return@register

            val isThrowing = event.clickType == ContainerInput.THROW || event.slotId == - 999
            val isSelling = menu.slots.getOrNull(event.slotId)?.container === player.inventory && isSellMenu()

            if (isThrowing || isSelling || type == ProtectType.HypixelBullshit) {
                if (protectNotification.value) NotificationManager.push("Action Blocked", "This item is protected!", 1500L)
                event.isCanceled = true
            }
        }

        register<ContainerEvent.Keyboard> {
            if (! protectBind.matches(event.key, mouse = false)) return@register
            if (! protectHoveredItem(event.screen)) return@register
            event.isCanceled = true
        }

        register<ContainerEvent.MouseClick> {
            if (! protectBind.matches(event.button, mouse = true)) return@register
            if (! protectHoveredItem(event.screen)) return@register
            event.isCanceled = true
        }

        register<KeyboardEvent.KeyPressed> {
            if (LocationUtils.inDungeon && DungeonListener.dungeonStarted && ! DungeonListener.dungeonEnded) return@register
            if (mc.gui.screen() != null) return@register
            if (! mc.options.keyDrop.matches(event.keyEvent)) return@register

            if (getProtectType(player.inventory.selectedItem) != ProtectType.None) {
                if (protectNotification.value) NotificationManager.push("Action Blocked", "This item is protected!", 1500L)
                event.isCanceled = true
            }
        }

        register<ContainerEvent.Render.Tooltip> {
            if (! showLore.value) return@register
            if (event.stack.isEmpty) return@register
            if (event.lore.isEmpty()) return@register
            val type = getProtectType(event.stack)
            if (type != ProtectType.None) {
                event.lore.add(1, Component.literal("§aItem Protected §7(${type.name})"))
            }
        }

        register<ContainerEvent.Render.Slot.Post> {
            onSlotDraw(event.context, event.slot.item, event.slot.x, event.slot.y)
        }
    }

    override fun CommandBuilder.command() {
        setName("protectitem")
        requires("Enable $name to protect items.") { enabled }
        runs {
            val heldItem = player.mainHandItem.takeUnless { it.isEmpty }
                ?: return@runs ChatUtils.modMessage("&cYou need to be holding an item.")
            protect(heldItem)
        }
    }

    private fun getProtectType(stack: ItemStack): ProtectType {
        if (stack.isEmpty) return ProtectType.None

        if (protectUUID.value) {
            val uuid = stack.itemUUID
            if (uuid.isNotBlank() && uuid in data.get().uuids) return ProtectType.UUID
        }

        if (protectID.value) {
            val id = stack.skyblockId
            if (id.isNotBlank() && id in data.get().ids) return ProtectType.SkyblockID
        }

        val data = stack.customData
        val name = stack.hoverName.unformattedText
        if (protectStarred.value && (data.getInt("upgrade_level").getOrDefault(0) > 0 || name.contains("✪"))) return ProtectType.Starred
        if (protectRarity.value && data.getInt("rarity_upgrades").getOrDefault(0) > 0) return ProtectType.RarityUpgraded
        if (data.getStringOr("quiver_arrow", "false").toBoolean() && PlayerUtils.getHotbarSlot(8) != stack) return ProtectType.HypixelBullshit

        return ProtectType.None
    }

    private fun isSellMenu(): Boolean {
        return player.containerMenu.slots.take(54).any { slot ->
            if (slot.item.isEmpty) return@any false

            val isHopper = slot.item.`is`(Items.HOPPER) && slot.item.hoverName.string.contains("Sell Item")
            val hasBuyback = slot.item.lore.any { it.contains("Click to buyback") }

            isHopper || hasBuyback
        }
    }

    private fun isSalvageMenu(screen: Screen, stack: ItemStack): Boolean {
        val inGui = screen.title.string.equalsOneOf("Salvage Items", "Draconic Sacrifice")
        val confirmStack = stack.hoverName.unformattedText.equalsOneOf("Salvage Items", "Confirm Salvage", "Draconic Altar")

        return inGui && confirmStack
    }

    fun onSlotDraw(context: GuiGraphicsExtractor, stack: ItemStack, x: Int, y: Int) {
        if (! enabled || ! showProtected.value || stack.isEmpty) return
        val type = getProtectType(stack)
        if (type != ProtectType.None && type != ProtectType.HypixelBullshit) {
            context.drawString("§aP", x + 1, y + 1, scale = 0.75)
        }
    }

    private fun protectHoveredItem(screen: AbstractContainerScreen<*>): Boolean {
        val stack = (screen as IAbstractContainerScreen).hoveredSlot?.item?.takeUnless { it.isEmpty } ?: return false
        protect(stack)
        return true
    }

    private fun protect(stack: ItemStack) {
        val label = stack.hoverName.formattedText
        val data = data.get()

        val (list, id) = when {
            stack.itemUUID.isNotBlank() -> if (protectUUID.value) data.uuids to stack.itemUUID else return NotificationManager.push("&cProtection Disabled", "Enable ${protectUUID.name} to protect this item.")
            stack.skyblockId.isNotBlank() -> if (protectID.value) data.ids to stack.skyblockId else return NotificationManager.push("&cProtection Disabled", "Enable ${protectID.name} to protect this item.")
            else -> return NotificationManager.push("Error", "Item has no protectable ID/UUID.")
        }

        if (list.remove(id)) NotificationManager.push("&cProtection Removed", "No longer protecting $label.")
        else {
            list.add(id)
            NotificationManager.push("&aProtection Added", "Now protecting $label.")
        }
    }

    private enum class ProtectType { UUID, SkyblockID, Starred, RarityUpgraded, None, HypixelBullshit }
}