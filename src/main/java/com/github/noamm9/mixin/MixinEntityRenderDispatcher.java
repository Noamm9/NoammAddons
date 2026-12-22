package com.github.noamm9.mixin;

import com.github.noamm9.event.EventBus;
import com.github.noamm9.event.impl.CheckEntityRenderEvent;
import com.github.noamm9.features.impl.visual.RenderOptimizer;
import com.github.noamm9.interfaces.IDepthTestedGlow;
import com.github.noamm9.interfaces.ITranslucentEntity;
import com.github.noamm9.utils.render.DepthTestGlow;
import com.github.noamm9.utils.render.TranslucentEntity;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.Entity;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityRenderDispatcher.class)
public class MixinEntityRenderDispatcher {
    @Inject(method = "shouldRender", at = @At("RETURN"), cancellable = true)
        //~ if <26.3 ', float partialTicks, CallbackInfoReturnable' -> ', CallbackInfoReturnable'
    private <T extends Entity> void onShouldRender(T entity, Frustum culler, double camX, double camY, double camZ, float partialTicks, CallbackInfoReturnable<Boolean> cir) {
        if (! cir.getReturnValue()) return;
        if (EventBus.post(new CheckEntityRenderEvent(entity))) {
            cir.setReturnValue(false);
        }
    }


    //#if CHEAT
    @Inject(method = "shouldRender", at = @At("RETURN"), cancellable = true, order = 999)
        //~ if <26.3 ', float partialTicks, CallbackInfoReturnable' -> ', CallbackInfoReturnable'
    private <T extends Entity> void forceRenderZeroPing(T entity, Frustum culler, double camX, double camY, double camZ, float partialTicks, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValue()) return;
        if (com.github.noamm9.features.impl.misc.ZeroPingCamera.shouldForceRender(entity)) cir.setReturnValue(true);
    }
    //#endif

    @WrapWithCondition(method = "submit", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/SubmitNodeCollector;submitFlame(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/entity/state/EntityRenderState;Lorg/joml/Quaternionf;)V"))
    public boolean redirectDisplayFireAnimation(SubmitNodeCollector instance, PoseStack poseStack, EntityRenderState entityRenderState, Quaternionf quaternionf) {
        return ! (RenderOptimizer.INSTANCE.enabled && RenderOptimizer.getHideFireOnEntities().getValue());
    }

    @Inject(method = "submit", at = @At("HEAD"))
    private void beginEntitySubmit(EntityRenderState renderState, CameraRenderState camera, double x, double y, double z, PoseStack poseStack, SubmitNodeCollector submitNodeCollector, CallbackInfo ci) {
        DepthTestGlow.active = ((IDepthTestedGlow) renderState).noammaddons$isDepthTested();
        TranslucentEntity.opacity = ((ITranslucentEntity) renderState).noammaddons$getOpacity();
    }

    @Inject(method = "submit", at = @At("RETURN"))
    private void endEntitySubmit(CallbackInfo ci) {
        DepthTestGlow.active = false;
        TranslucentEntity.opacity = 1f;
    }
}