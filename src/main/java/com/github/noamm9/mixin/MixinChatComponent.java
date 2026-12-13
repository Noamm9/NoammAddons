package com.github.noamm9.mixin;

import com.github.noamm9.NoammAddons;
import com.github.noamm9.event.EventBus;
import com.github.noamm9.event.impl.PrintMessageEvent;
import com.github.noamm9.features.impl.dungeon.solvers.puzzles.QuizSolver;
import com.github.noamm9.interfaces.IChatComponent;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(ChatComponent.class)
public abstract class MixinChatComponent implements IChatComponent {
    @Shadow @Final private List<GuiMessage.Line> trimmedMessages;
    @Shadow private int chatScrollbarPos;

    @Shadow public abstract boolean isChatFocused();
    @Shadow protected abstract int getWidth();
    @Shadow protected abstract double getScale();
    @Shadow public abstract int getLinesPerPage();
    @Shadow protected abstract int getLineHeight();

    @Inject(method = "addServerSystemMessage", at = @At("HEAD"), cancellable = true)
    private void clearMessages(Component message, CallbackInfo ci) {
        if (EventBus.post(new PrintMessageEvent(message))) ci.cancel();
    }

    @ModifyArg(method = "addServerSystemMessage", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/ChatComponent;addMessage(Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/MessageSignature;Lnet/minecraft/client/multiplayer/chat/GuiMessageSource;Lnet/minecraft/client/multiplayer/chat/GuiMessageTag;)V"), index = 0)
    private Component highlightQuizAnswer(Component message) {
        return QuizSolver.INSTANCE.highlightForDisplay(message);
    }

    @Override
    public List<GuiMessage.Line> getVisibleMessages() {
        return this.trimmedMessages;
    }

    @Override
    public double getLineIndex() {
        if (! isChatFocused()) return - 1;
        var mx = screenToChatX(NoammAddons.getMc().mouseHandler.getScaledXPos(NoammAddons.getMc().getWindow()));
        var my = screenToChatY(NoammAddons.getMc().mouseHandler.getScaledYPos(NoammAddons.getMc().getWindow()));
        var maxX = Math.floor(getWidth() / getScale());

        if (mx < - 4.0) return - 1;
        if (mx > maxX) return - 1;

        var maxLines = Math.min(getLinesPerPage(), trimmedMessages.size());
        if (my >= 0 && my < maxLines) {
            int index = (int) Math.floor(my + chatScrollbarPos);
            if (index >= 0 && index < trimmedMessages.size()) return index;
        }

        return - 1;
    }

    @Unique
    private double screenToChatX(double x) {
        return (x / getScale()) - 4.0;
    }

    @Unique
    private double screenToChatY(double y) {
        double scaledHeight = NoammAddons.getMc().getWindow().getGuiScaledHeight();
        double yFromBottom = scaledHeight - y - 40.0;
        return yFromBottom / (getScale() * getLineHeight());
    }
}
