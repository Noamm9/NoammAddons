package com.github.noamm9.mixin;

import com.github.noamm9.debug.DebugHUD;
import com.github.noamm9.event.EventBus;
import com.github.noamm9.event.impl.ActionBarMessageEvent;
import com.github.noamm9.event.impl.RenderOverlayEvent;
import com.github.noamm9.features.impl.general.ItemRarityFeature;
import com.github.noamm9.features.impl.misc.Camera;
import com.github.noamm9.features.impl.misc.Tweaks;
import com.github.noamm9.features.impl.visual.*;
import com.github.noamm9.utils.ChatUtils;
import com.github.noamm9.utils.location.LocationUtils;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.*;
import net.minecraft.client.gui.contextualbar.ContextualBar;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Hud.class)
public abstract class MixinGui {
    @Shadow @Final private Minecraft minecraft;
    @Shadow @Nullable private Component title;
    @Shadow @Nullable private Component subtitle;

    @Inject(method = "extractArmor", at = @At("HEAD"), cancellable = true)
    private static void renderArmor(GuiGraphicsExtractor graphics, Player player, int yLineBase, int numHealthRows, int healthRowHeight, int xLeft, CallbackInfo ci) {
        if (PlayerHud.INSTANCE.enabled && PlayerHud.getHideArmorbar().getValue()) ci.cancel();
    }

    @Inject(method = "extractPlayerHealth", at = @At("HEAD"), cancellable = true)
    public void renderPlayerHealth(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        if (PlayerHud.INSTANCE.enabled && PlayerHud.getHideHealthbar().getValue()) ci.cancel();
    }

    @Inject(method = "extractFood", at = @At("HEAD"), cancellable = true)
    public void renderFood(GuiGraphicsExtractor graphics, Player player, int yLineBase, int xRight, CallbackInfo ci) {
        if (PlayerHud.INSTANCE.enabled && PlayerHud.getHideFoodbar().getValue()) ci.cancel();
    }

    @WrapOperation(method = "extractHotbarAndDecorations", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/contextualbar/ContextualBar;extractBackground(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V"))
    private void aaaaa(ContextualBar instance, GuiGraphicsExtractor guiGraphicsExtractor, DeltaTracker deltaTracker, Operation<Void> original) {
        if (PlayerHud.INSTANCE.enabled && PlayerHud.getHideXpbar().getValue()) return;
        original.call(instance, guiGraphicsExtractor, deltaTracker);
    }

    @WrapOperation(method = "extractHotbarAndDecorations", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/contextualbar/ContextualBar;extractExperienceLevel(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/gui/Font;I)V"))
    private void bbbbb(GuiGraphicsExtractor graphics, Font font, int experienceLevel, Operation<Void> original) {
        if (PlayerHud.INSTANCE.enabled && PlayerHud.getHideXpbar().getValue() && ! PlayerHud.getKeepXpLevel().getValue()) return;
        original.call(graphics, font, experienceLevel);
    }

    @WrapOperation(method = "extractHotbarAndDecorations", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/contextualbar/ContextualBar;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V"))
    private void ccccc(ContextualBar instance, GuiGraphicsExtractor guiGraphicsExtractor, DeltaTracker deltaTracker, Operation<Void> original) {
        if (PlayerHud.INSTANCE.enabled && PlayerHud.getHideXpbar().getValue()) return;
        original.call(instance, guiGraphicsExtractor, deltaTracker);
    }

    @ModifyExpressionValue(method = { "extractPlayerHealth", "extractVehicleHealth" }, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;guiHeight()I"))
    private int onStatBarsGuiHeight(int original) {
        if (! PlayerHud.INSTANCE.enabled || ! PlayerHud.getHideXpbar().getValue()) return original;
        return original + ContextualBar.HEIGHT;
    }

    @Inject(method = "extractTitle", at = @At(value = "INVOKE", target = "Lorg/joml/Matrix3x2fStack;scale(FF)Lorg/joml/Matrix3x2f;", ordinal = 0, shift = At.Shift.AFTER))
    private void onScaleTitle(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (title == null) return;

        float maxWidth = minecraft.getWindow().getGuiScaledWidth() * 0.85f;
        float currentWidth = minecraft.font.width(title) * 4.0f;
        if (currentWidth > maxWidth) {
            float scaleFactor = maxWidth / currentWidth;
            graphics.pose().scale(scaleFactor);
        }
    }

    @Inject(method = "extractTitle", at = @At(value = "INVOKE", target = "Lorg/joml/Matrix3x2fStack;scale(FF)Lorg/joml/Matrix3x2f;", ordinal = 1, shift = At.Shift.AFTER))
    private void onScaleSubtitle(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (subtitle == null) return;

        float maxWidth = minecraft.getWindow().getGuiScaledWidth() * 0.85f;
        float currentWidth = minecraft.font.width(subtitle) * 2.0f;
        if (currentWidth > maxWidth) {
            float scaleFactor = maxWidth / currentWidth;
            graphics.pose().scale(scaleFactor);
        }
    }

    @Inject(method = "extractRenderState", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Hud;extractSleepOverlay(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V"))
    public void onRenderHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (((Hud) (Object) this).isHidden()) return;
        if (this.minecraft.debugEntries.isOverlayVisible()) return;
        EventBus.post(new RenderOverlayEvent(graphics));

        DebugHUD.render(graphics);
    }

    @Inject(method = "extractRenderState", at = @At(value = "HEAD"))
    public void onRenderHudPre(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (! DarkMode.getTintHud().getValue()) DarkMode.drawOverlay(graphics);
    }

    @Inject(method = "extractRenderState", at = @At(value = "TAIL"))
    public void onRenderHudPost(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (DarkMode.getTintHud().getValue()) DarkMode.drawOverlay(graphics);
    }

    @Inject(method = "extractPortalOverlay", at = @At("HEAD"), cancellable = true)
    public void onRenderPortalOverlay(GuiGraphicsExtractor graphics, float alpha, CallbackInfo ci) {
        if (Camera.INSTANCE.enabled && Camera.getHidePortalOverlay().getValue()) ci.cancel();
    }

    //#if CHEAT
    @Inject(method = "extractConfusionOverlay", at = @At("HEAD"), cancellable = true)
    public void onRenderConfusionOverlay(GuiGraphicsExtractor graphics, float strength, CallbackInfo ci) {
        if (Camera.INSTANCE.enabled && Camera.getDisableNausea().getValue()) ci.cancel();
    }
    //#endif

    @Inject(method = "extractScoreboardSidebar", at = @At("HEAD"), cancellable = true)
    public void renderScoreboardSidebar(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (Scoreboard.INSTANCE.enabled) ci.cancel();
    }

    @ModifyVariable(method = "setOverlayMessage", at = @At("HEAD"), argsOnly = true)
    private Component onSetOverlayMessage(Component string) {
        var event = new ActionBarMessageEvent(string);
        if (EventBus.post(event) || ChatUtils.INSTANCE.removeFormatting(event.getMessage()).isBlank()) return null;
        return Component.literal(event.getMessage());
    }

    @Inject(method = "extractEffects", at = @At("HEAD"), cancellable = true)
    private void onRenderEffects(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (LocationUtils.inSkyblock) ci.cancel();
    }

    @Inject(method = "extractSlot", at = @At("HEAD"))
    private void onRenderHotbarSlot(GuiGraphicsExtractor graphics, int x, int y, DeltaTracker deltaTracker, Player player, ItemStack itemStack, int seed, CallbackInfo ci) {
        if (! ItemRarityFeature.INSTANCE.enabled) return;
        if (ItemRarityFeature.getDrawOnHotbar().getValue()) {
            ItemRarityFeature.onSlotDraw(graphics, itemStack, x, y);
        }
    }

    @Inject(method = "extractSelectedItemName", at = @At("HEAD"), cancellable = true)
    private void onItemOverlayMessage(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        if (Tweaks.INSTANCE.enabled && Tweaks.getHideHotbarTooltips().getValue()) ci.cancel();
    }
}