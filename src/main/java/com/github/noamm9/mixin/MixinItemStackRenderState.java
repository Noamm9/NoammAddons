package com.github.noamm9.mixin;

import com.github.noamm9.features.impl.misc.Tweaks;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.special.PlayerHeadSpecialRenderer;
import net.minecraft.world.item.ItemDisplayContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemStackRenderState.class)
public abstract class MixinItemStackRenderState {
    @Shadow ItemDisplayContext displayContext;
    @Shadow private int activeLayerCount;
    @Shadow private ItemStackRenderState.LayerRenderState[] layers;

    @Inject(method = "submit", at = @At("HEAD"))
    private void applyLegacyHeldSkull(PoseStack poseStack, SubmitNodeCollector collector, int lightCoords, int overlayCoords, int outlineColor, CallbackInfo ci) {
        if (! noammaddons$isLegacyHeldSkull()) return;
        poseStack.pushPose();
        Tweaks.transformHead(poseStack, displayContext.leftHand());
    }

    @Inject(method = "submit", at = @At("RETURN"))
    private void popLegacyHeldSkull(PoseStack poseStack, SubmitNodeCollector collector, int lightCoords, int overlayCoords, int outlineColor, CallbackInfo ci) {
        if (! noammaddons$isLegacyHeldSkull()) return;
        poseStack.popPose();
    }

    @Unique
    private boolean noammaddons$isLegacyHeldSkull() {
        if (! Tweaks.INSTANCE.enabled || ! Tweaks.getLegacyHeldSkull().getValue() || ! displayContext.firstPerson()) return false;

        for (int i = 0; i < activeLayerCount; i++) {
            // PackDisabler can render non-head items with a player head model.
            if (((IItemStackLayerRenderState) layers[i]).getSpecialRenderer() instanceof PlayerHeadSpecialRenderer) return true;
        }

        return false;
    }
}