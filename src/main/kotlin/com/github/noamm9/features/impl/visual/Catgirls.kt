package com.github.noamm9.features.impl.visual

import com.github.noamm9.NoammAddons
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
import java.awt.Color

object Catgirls: Feature("Random catgirl images for other features") {
    private class Bg(val id: Identifier) {
        var w = 0
        var h = 0
        var loading = false
        var retryLoadingTime = 0L
    }
    private val bgs = mutableMapOf<String, Bg>()
    private fun bgOf(key: String) = bgs.getOrPut(key) {
        Bg(Identifier.fromNamespaceAndPath(NoammAddons.MOD_ID, "catgirl_bg_$key"))
    }

    private suspend fun download(): NativeImage {
        val json = WebUtils.getAs<JsonObject>("https://nekos.best/api/v2/neko").getOrThrow()
        val url = json["results"]!!.jsonArray[0].jsonObject["url"]!!.jsonPrimitive.content
        val bytes = WebUtils.get(url).getOrThrow().bodyAsBytes()
        return NativeImage.read(bytes.inputStream())
    }

    // Requests a new catgirl image for key
    // The old one stays put until a new one arrives/fails so theres no state where there isn't a catgirl bg available for said key
    fun refreshBg(key: String) {
        if (! enabled) return
        val bg = bgOf(key)
        if (bg.loading) return
        bg.loading = true

        ThreadUtils.async {
            val image = runCatching { download() }.getOrNull()
            mc.submit {
                if (image != null && bgs[key] !== bg) image.close()
                else if (image != null) {
                    mc.textureManager.register(bg.id, DynamicTexture({ "CATGIRL_BG_$key" }, image))
                    bg.w = image.width
                    bg.h = image.height
                } else bg.retryLoadingTime = System.currentTimeMillis() + 10_000
                bg.loading = false
            }
        }
    }

    // Frees the texture for the key
    fun dropBg(key: String) {
        val bg = bgs.remove(key) ?: return
        mc.textureManager.release(bg.id)
    }

    fun dropAllBgs() = bgs.keys.toList().forEach(::dropBg)

    // Draws a unique catgirl image using key over the rect
    // Returns false if nothing was drawn
    fun drawBg(key: String, ctx: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int, color: Color): Boolean {
        if (! enabled) return false
        val bg = bgOf(key)
        if (bg.w == 0) {
            // first use && retry and failure
            if (System.currentTimeMillis() > bg.retryLoadingTime) refreshBg(key)
            return false
        }

        val scale = maxOf(w.toFloat() / bg.w, h.toFloat() / bg.h)
        val scaledW = (bg.w * scale).toInt().coerceAtLeast(w)
        val scaledH = (bg.h * scale).toInt().coerceAtLeast(h)

        val cropW = ((scaledW - w) / 2).toFloat() // equal crop from left and right (horizontally centered)

        ctx.blit(
            RenderPipelines.GUI_TEXTURED,
            bg.id,
            x, y, cropW, 0f, // 0f so cropping is done from the bottom (cuz the faces of catgirls are usually at top)
            w, h, scaledW, scaledH,
            color.rgb
        )
        return true
    }

    override fun onDisable() {
        super.onDisable()
        dropAllBgs()
    }
}