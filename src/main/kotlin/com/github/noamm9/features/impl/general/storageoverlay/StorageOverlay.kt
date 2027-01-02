package com.github.noamm9.features.impl.general.storageoverlay

import com.github.noamm9.NoammAddons
import com.github.noamm9.config.types.*
import com.github.noamm9.event.impl.*
import com.github.noamm9.event.priority.EventPriority
import com.github.noamm9.features.Feature
import com.github.noamm9.features.impl.general.ItemTooltip
import com.github.noamm9.init.types.ICustomMenu
import com.github.noamm9.utils.ChatUtils.unformattedText
import com.github.noamm9.utils.ThreadUtils
import com.github.noamm9.utils.catch
import com.github.noamm9.utils.location.LocationUtils
import com.github.noamm9.utils.network.NoammAPI
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.ContainerScreen
import net.minecraft.nbt.*
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.*
import java.io.File
import java.nio.file.*
import java.util.*
import kotlin.jvm.optionals.getOrNull

object StorageOverlay: Feature("Shows all storage pages in an overlay when opening storage."), ICustomMenu {
    val scaleSetting by SliderSetting("Scale", 1.0f, 0.5f, 2.0f, 0.05f).withDescription("The scale of the menu")
    val columnsSetting by SliderSetting("Columns", 3, 1, 10, 1).withDescription("The number of max pages to show on each row")
    val maxHeightSetting by SliderSetting("Max Height", 324, 80, 600, 1).withDescription("The maximum height of the entire menu")
    val scrollSpeedSetting by SliderSetting("Scroll Speed", 10, 1, 50, 1).withDescription("How fast you scroll")
    val retainScrollSetting by ToggleSetting("Retain Scroll", true).withDescription("Keeps the scroll offset after closing the menu")
    val enableTooltipInStorage by ToggleSetting("Tooltip Scroll").withDescription("Enables Item Tooltip Scrolling. (requires ${ItemTooltip.name} to be enabled)")
    val hideNonMatchingPages by ToggleSetting("Hide Non-Matching Pages").withDescription("Hides storage pages without an item matching the current inventory search")
    val lockGlassPanes by ToggleSetting("Lock Glass Panes").withDescription("Makes glass panes in storage pages unclickable and hides their tooltip")
    val alwaysShowCustomNames by ToggleSetting("Always Show Custom Names", true).jsonName("Show Custom Names").withDescription("Shows custom titles on inactive pages. When disabled, only the open page has a title. Default titles are only shown on the open page")
    val storageNames by MapSetting<Int, String>("Custom Names")

    private val storageDir = File(mc.gameDirectory, "config/${NoammAddons.MOD_NAME}/storage").also(File::mkdirs)
    private val dataFile get() = File(storageDir, dataProfile?.let { "${mc.user.profileId}_$it.nbt" } ?: "${mc.user.profileId}.nbt")
    private var dataProfile: String? = null
    @Volatile var storageMenuData: SortedMap<StoragePage, NBTInventory?> = TreeMap()
    private val saveMutex = Mutex()
    private var loaded = false

    private var currentMenu: StorageMenu? = null
    private var active: StorageOverlayScreen? = null

    @JvmField @Volatile var inStorageTransition = false

    @JvmStatic
    fun activeFor(screen: ContainerScreen) = active?.takeIf { it.containerScreen === screen }
    override fun isActive() = (mc.gui.screen() as? ContainerScreen)?.let(::activeFor) != null

    private val emptyStorageSlotItems = listOf(
        Blocks.STAINED_GLASS_PANE.red().asItem(),
        Blocks.STAINED_GLASS_PANE.brown().asItem(),
        Items.DYE.gray()
    )

    fun isLockedPane(stack: ItemStack) = lockGlassPanes.value && Block.byItem(stack.item).let { it == Blocks.GLASS_PANE || it is StainedGlassPaneBlock }

    override fun init() {
        register<KeyboardEvent.KeyPressed>(EventPriority.HIGHEST) {
            val screen = mc.gui.screen() as? ContainerScreen ?: return@register
            if (activeFor(screen)?.onNameKeyPressed(event.keyEvent) == true) event.isCanceled = true
        }

        register<KeyboardEvent.CharTyped>(EventPriority.HIGHEST) {
            val screen = mc.gui.screen() as? ContainerScreen ?: return@register
            if (activeFor(screen)?.onNameCharTyped(event.charEvent) == true) event.isCanceled = true
        }

        register<ContainerFullyOpenedEvent> {
            if (! LocationUtils.inSkyblock) return@register
            val screen = mc.gui.screen() as? ContainerScreen ?: return@register
            if (screen.menu.containerId != event.windowId) return@register
            if (screen.title.unformattedText != event.title.unformattedText) return@register
            val menu = currentMenu ?: return@register
            saveContent(menu)
        }

        register<MainThreadPacketReceivedEvent.Pre> {
            if (event.packet !is ClientboundContainerClosePacket) return@register
            val overlay = active ?: return@register
            overlay.saveEditingName()
            currentMenu?.let(::saveContent)
            overlay.isExiting = true
            active = null
            inStorageTransition = true
            ThreadUtils.setTimeout(250) { inStorageTransition = false }
        }

        register<PacketEvent.Sent> {
            if (event.packet !is ServerboundContainerClosePacket) return@register
            val overlay = active ?: return@register
            mc.execute {
                if (active !== overlay) return@execute
                overlay.saveEditingName()
                currentMenu?.let(::saveContent)
                overlay.isExiting = true
                active = null
                if (mc.gui.screen() === overlay.containerScreen) mc.gui.setScreen(null)
                overlay.containerScreen = null
                overlay.storageMenu = null
            }
        }
    }

    @JvmStatic
    fun onScreenChange(oldScreen: Screen?, newScreen: Screen?): Screen? {
        if (! LocationUtils.inSkyblock) return null
        if (oldScreen == null && newScreen == null) return null

        if (LocationUtils.profileId != dataProfile) {
            dataProfile = LocationUtils.profileId
            storageMenuData = TreeMap()
            loaded = false
        }

        val screen = newScreen as? ContainerScreen
        val menu = StorageMenu.get(screen)
        val overlay = oldScreen as? StorageOverlayScreen ?: active
        if (oldScreen !== newScreen) overlay?.saveEditingName()

        if (currentMenu == null && menu == null) loadData()
        currentMenu?.let(::saveContent)
        menu?.let(::saveContent)
        currentMenu = menu

        if (oldScreen === active?.containerScreen) {
            active?.containerScreen = null
            active?.storageMenu = null
            active = null
        }

        if (newScreen == null && overlay != null && ! overlay.isExiting && overlay.containerScreen != null) return overlay
        if (screen == null) return null
        if (overlay?.isExiting == true) return null
        val currentMenu = currentMenu ?: return null

        inStorageTransition = false

        active = (overlay ?: StorageOverlayScreen()).also {
            it.containerScreen = screen
            it.storageMenu = currentMenu
            if (overlay == null) it.pendingCenterPage = (currentMenu as? StorageMenu.Page)?.storagePage
        }

        return null
    }

    private fun saveContent(menu: StorageMenu) {
        if (menu is StorageMenu.Overview) return saveOverview(menu, storageMenuData)
        if (menu is StorageMenu.Page) return savePage(menu, storageMenuData)
    }

    private fun saveOverview(handler: StorageMenu.Overview, data: SortedMap<StoragePage, NBTInventory?>) {
        var changed = false
        for ((index, stack) in handler.handler.slots.map { it.item }.withIndex()) {
            if (stack.isEmpty) continue
            val slot = StoragePage.overview(index) ?: continue
            val isEmpty = stack.item in emptyStorageSlotItems
            if (slot in data) {
                if (isEmpty) {
                    data.remove(slot)
                    changed = true
                }
                continue
            }
            if (! isEmpty) {
                data[slot] = null
                changed = true
            }
        }
        if (changed) ThreadUtils.async(::saveData)
    }

    private fun savePage(handler: StorageMenu.Page, data: SortedMap<StoragePage, NBTInventory?>) {
        val slot = handler.storagePage
        val gui = handler.handler

        val end = (gui.rowCount * 9).takeIf { it > 9 } ?: return
        val chestItems = gui.slots.subList(9, end).map { it.item.copy() }
        if (chestItems.isEmpty()) return

        data[slot] = NBTInventory(chestItems)
        ThreadUtils.async(::saveData)
    }

    private suspend fun saveData() = saveMutex.withLock {
        Files.createDirectories(storageDir.toPath())
        val file = dataFile
        val root = CompoundTag()

        for ((slot, inv) in storageMenuData) inv?.let {
            root.putString("${slot.index}_inv", it.encode())
        }

        val tempFile = file.toPath().resolveSibling("${file.name}.${UUID.randomUUID()}.tmp")
        try {
            NbtIo.writeCompressed(root, tempFile)
            try {
                Files.move(tempFile, file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            }
            catch (_: AtomicMoveNotSupportedException) {
                Files.move(tempFile, file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
        finally {
            Files.deleteIfExists(tempFile)
        }
    }

    private fun loadData() {
        if (storageMenuData.isNotEmpty()) return
        val file = dataFile.takeIf(File::exists) ?: return ThreadUtils.async(::loadFromApi)
        val root = catch { NbtIo.readCompressed(file.toPath(), NbtAccounter.uncompressedQuota()) }
            ?: return ThreadUtils.async(::loadFromApi)

        val data = TreeMap<StoragePage, NBTInventory?>()

        for (i in 0 until 27) {
            val invKey = "${i}_inv"
            if (! root.contains(invKey)) continue

            val slot = StoragePage(i)
            val inventory = NBTInventory.decode(root.getString(invKey).getOrNull() ?: "")
            data[slot] = inventory
        }

        storageMenuData = data
    }

    private suspend fun loadFromApi() {
        if (loaded) return
        loaded = true
        val profile = dataProfile
        NoammAPI.getStorage(mc.user.profileId.toString()).onSuccess {
            if (profile != dataProfile) return@onSuccess
            val data = TreeMap<StoragePage, NBTInventory?>()
            it.enderchest.forEach { (i, stacks) -> data[StoragePage(i)] = NBTInventory(stacks) }
            it.backpack.forEach { (i, stacks) -> data[StoragePage(i + 9)] = NBTInventory(stacks) }
            storageMenuData = data
            ThreadUtils.async(::saveData)
        }
    }
}