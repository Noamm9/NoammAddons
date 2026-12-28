package com.github.noamm9.features.impl.misc.sound

import com.github.noamm9.config.PogObject
import com.github.noamm9.event.impl.WorldChangeEvent
import com.github.noamm9.features.Feature
import com.github.noamm9.features.IFeatureWindow
import com.github.noamm9.ui.clickgui.ClickGuiScreen
import com.github.noamm9.utils.SoundUtils
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvent
import java.util.*
import kotlin.math.roundToInt

object SoundManager: Feature("Adjust volumes for every sound in the game"), IFeatureWindow {
    private val volumes = PogObject("noammaddons_sounds", mutableMapOf<String, Float>())
    private val recentSounds = Collections.synchronizedSet<Identifier>(mutableSetOf())
    @Volatile var recentSoundsVersion = 0L

    override fun Feature.createWindow() = SoundManagerWindow(this)

    override fun init() {
        volumes.get().replaceAll { _, multiplier -> normalizePercent((multiplier * 100f).roundToInt()) / 100f }

        register<WorldChangeEvent> { recentSounds.clear() }
    }

    @JvmStatic
    fun getMultiplier(id: String) = if (enabled) volumes.get().getOrDefault(id, 1f) else 1f

    @JvmStatic
    fun recordPlayedSound(sound: SoundInstance) {
        if ((mc.gui.screen() as? ClickGuiScreen)?.isWindowOpen(this) == true) return
        recentSounds.add(sound.identifier)

        if (recentSounds.size > 100) recentSounds.remove(recentSounds.first())
        recentSoundsVersion ++
    }

    fun getVolumePercent(id: String) = (volumes.get().getOrDefault(id, 1f) * 100f).roundToInt()
    fun setVolumePercent(id: String, percent: Int) {
        val multiplier = normalizePercent(percent) / 100f
        if (multiplier == 1f) volumes.get().remove(id) else volumes.get()[id] = multiplier
    }
    fun playPreview(sound: SoundEvent) {
        SoundUtils.playSound(sound, 0.25f, 1f)
    }

    fun getRecentSoundIds() = recentSounds.map(Identifier::toString).asReversed()

    private fun normalizePercent(percent: Int) = ((percent.toFloat() / 5).roundToInt() * 5).coerceIn(0, 200)
}