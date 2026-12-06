package com.github.noamm9.features.impl.visual

import com.github.noamm9.NoammAddons
import com.github.noamm9.config.types.ButtonSetting
import com.github.noamm9.config.types.SliderSetting
import com.github.noamm9.event.impl.RenderOverlayEvent
import com.github.noamm9.features.Feature
import com.github.noamm9.utils.ThreadUtils
import com.github.noamm9.utils.network.WebUtils
import com.mojang.blaze3d.platform.NativeImage
import io.ktor.client.statement.bodyAsBytes
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier

object Catgirls: Feature("Shows a random catgirl on screen") {
    private val TEXTURE_ID = Identifier.fromNamespaceAndPath(NoammAddons.MOD_ID, "catgirl")
    private var imgW = 1
    private var imgH = 1
    private var hideAt = 0L

    val opacity by SliderSetting("Opacity", 70, 0, 100, 5, "%")
    val duration by SliderSetting("Duration", 3, 1, 30, 1, "s")
    val trigger by ButtonSetting("Trigger manually") { fetch() }

    private fun fetch() = ThreadUtils.async {
        val json = WebUtils.getAs<JsonObject>("https://nekos.best/api/v2/neko").getOrThrow()
        val url = json["results"]!!.jsonArray[0].jsonObject["url"]!!.jsonPrimitive.content
        val bytes = WebUtils.get(url).getOrThrow().bodyAsBytes()
        val image = NativeImage.read(bytes.inputStream())

        mc.submit {
            imgW = image.width
            imgH = image.height
            mc.textureManager.register(TEXTURE_ID, DynamicTexture({ "CATGIRL" }, image))
            hideAt = System.currentTimeMillis() + duration.value * 1000L
        }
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
            ((opacity.value * 255 / 100).toInt() shl 24) or 0xFFFFFF
        )
    }
}