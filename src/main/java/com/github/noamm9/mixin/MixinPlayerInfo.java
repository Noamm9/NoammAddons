package com.github.noamm9.mixin;

import com.github.noamm9.features.impl.dev.cosmetics.badges.BadgeText;
import com.github.noamm9.interfaces.ITabListEntry;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerInfo.class)
public class MixinPlayerInfo implements ITabListEntry {
    @Shadow @Final private GameProfile profile;
    @Unique private String noammaddons$tabIgn;

    @Inject(method = "setTabListDisplayName", at = @At("TAIL"))
    private void parseTabIgn(Component tabListDisplayName, CallbackInfo ci) {
        noammaddons$tabIgn = tabListDisplayName == null ? null : BadgeText.parseTabIgn(tabListDisplayName);
    }

    @Override
    public String noammaddons$getIgn() {
        return noammaddons$tabIgn != null ? noammaddons$tabIgn : profile.name();
    }
}