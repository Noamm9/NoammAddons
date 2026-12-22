package com.github.noamm9.mixin;

import com.github.noamm9.features.impl.misc.TimeChanger;
import net.minecraft.client.renderer.fog.environment.AtmosphericFogEnvironment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AtmosphericFogEnvironment.class)
public class MixinAtmosphericFogEnvironment {
    @Inject(method = "getBaseColor", at = @At("HEAD"))
    private void onGetBaseColorPre(CallbackInfoReturnable<?> cir) {
        TimeChanger.extractingSky = TimeChanger.INSTANCE.enabled;
    }

    @Inject(method = "getBaseColor", at = @At("RETURN"))
    private void onGetBaseColorPost(CallbackInfoReturnable<?> cir) {
        TimeChanger.extractingSky = false;
    }
}