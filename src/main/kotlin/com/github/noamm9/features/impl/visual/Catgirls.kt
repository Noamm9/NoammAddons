package com.github.noamm9.features.impl.visual

import com.github.noamm9.NoammAddons
import com.github.noamm9.config.types.ButtonSetting
import com.github.noamm9.config.types.SliderSetting
import com.github.noamm9.config.types.ToggleSetting
import com.github.noamm9.event.impl.RenderOverlayEvent
import com.github.noamm9.event.impl.WorldChangeEvent
import com.github.noamm9.features.Feature
import com.github.noamm9.utils.ThreadUtils
import com.github.noamm9.utils.network.WebUtils
import com.mojang.blaze3d.platform.NativeImage
import io.ktor.client.statement.bodyAsBytes
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier
import com.github.noamm9.utils.ColorUtils.withAlpha
import java.awt.Color

object Catgirls: Feature("Shows a random catgirl on screen") {
    private val TEXTURE_ID = Identifier.fromNamespaceAndPath(NoammAddons.MOD_ID, "catgirl")
    private var imgW = 1
    private var imgH = 1
    private var hideAt = 0L

    private val BG_ID = Identifier.fromNamespaceAndPath(NoammAddons.MOD_ID, "catgirl_scoreboard_bg")
    private var scoreboardBgW = 0
    private var scoreboardBgH = 0
    private var scoreboardBgLoading = false

    val opacity by SliderSetting("Opacity", 70, 0, 100, 5, "%")
    val duration by SliderSetting("Duration", 3, 1, 30, 1, "s")
    val trigger by ButtonSetting("Trigger manually") { fetch() }
    val scoreboardBg by ToggleSetting("Scoreboard background").withDescription("Uses the scoreboard's opacity")

    private suspend fun download(): NativeImage {
        val json = WebUtils.getAs<JsonObject>("https://nekos.best/api/v2/neko").getOrThrow()
        val url = json["results"]!!.jsonArray[0].jsonObject["url"]!!.jsonPrimitive.content
        val bytes = WebUtils.get(url).getOrThrow().bodyAsBytes()
        return NativeImage.read(bytes.inputStream())
    }

    private fun fetchBg() {
        scoreboardBgLoading = true
        ThreadUtils.async {
            val image = download()
            mc.submit {
                mc.textureManager.register(BG_ID, DynamicTexture({ "CATGIRL_SCOREBOARD_BG" }, image))
                scoreboardBgH = image.height
                scoreboardBgW = image.width
            }
        }
    }

    fun drawScoreboardBg(ctx: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int, color: Color): Boolean {
        if (! enabled || ! scoreboardBg.value) return false
        if (scoreboardBgW == 0) {
            if (! scoreboardBgLoading) fetchBg()
            return false
        }

        val scale = maxOf(w.toFloat() / scoreboardBgW, h.toFloat() / scoreboardBgH)
        val scaledW = (scoreboardBgW * scale).toInt().coerceAtLeast(w)
        val scaledH = (scoreboardBgH * scale).toInt().coerceAtLeast(h)

        val overflowW = scaledW - w
        val overflowH = scaledH - h

        val cropW = (overflowW / 2).toFloat() // equal crop from left and right (horizontally centered)
        val cropH = 0f // crop from bottom (cuz the faces of catgirls are usually at top)

        ctx.blit(
            RenderPipelines.GUI_TEXTURED,
            BG_ID,
            x, y, cropW, cropH,
            w, h, scaledW, scaledH,
            color.rgb
        )
        return true
    }

    private fun fetch() = ThreadUtils.async {
        val image = download()

        mc.submit {
            imgW = image.width
            imgH = image.height
            mc.textureManager.register(TEXTURE_ID, DynamicTexture({ "CATGIRL" }, image))
            hideAt = System.currentTimeMillis() + duration.value * 1000L
        }
    }

    private val worldChange = register<WorldChangeEvent> {
        scoreboardBgW = 0
        scoreboardBgLoading = false
    }

    private val overlay = register<RenderOverlayEvent> {
        if (System.currentTimeMillis() > hideAt) return@register

        val sw = mc.window.guiScaledWidth
        val sh = mc.window.guiScaledHeight
        val scale = minOf(1f, sw.toFloat() / imgW, sh.toFloat() / imgH)
        val w = (imgW * scale).toInt()
        val h = (imgH * scale).toInt()

        event.context.blit(
            RenderPipelines.GUI_TEXTURED,
            TEXTURE_ID,
            (sw - w) / 2, (sh - h) / 2, 0f, 0f,
            w, h, w, h,
            Color.WHITE.withAlpha(opacity.value / 100f).rgb
        )
    }
}