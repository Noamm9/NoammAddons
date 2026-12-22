package com.github.noamm9.mixin;

import com.github.noamm9.features.impl.misc.TimeChanger;
import net.minecraft.client.renderer.SkyRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SkyRenderer.class)
public class MixinSkyRenderer {
    @Inject(method = "extractRenderState", at = @At("HEAD"))
    private void onExtractRenderStatePre(CallbackInfo ci) {
        TimeChanger.extractingSky = TimeChanger.INSTANCE.enabled;
    }

    @Inject(method = "extractRenderState", at = @At("RETURN"))
    private void onExtractRenderStatePost(CallbackInfo ci) {
        TimeChanger.extractingSky = false;
    }
}