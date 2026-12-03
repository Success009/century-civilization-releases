package com.century.civilization.mixin;

import com.mojang.authlib.GameProfile;
import java.time.Instant;
import net.minecraft.client.multiplayer.chat.ChatListener;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.network.chat.contents.objects.PlayerSprite;
import net.minecraft.world.item.component.ResolvableProfile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Puts the sender's head (face and hat layer) in front of every player chat message.
 * The head's skin goes through PlayerSkinRenderCache, which RenderInfoSkinMixin overrides.
 * The sender is stored at HEAD in a static (render thread only), then used when the message is added.
 */
@Mixin(ChatListener.class)
public abstract class ChatHeadMixin {
    private static GameProfile century$sender;

    @Inject(method = "showMessageToPlayer", at = @At("HEAD"))
    private void century$rememberSender(ChatType.Bound bound, PlayerChatMessage message, Component decorated,
                                        GameProfile sender, boolean onlyShowSecure, Instant received,
                                        CallbackInfoReturnable<Boolean> cir) {
        century$sender = sender;
    }

    @ModifyArg(method = "showMessageToPlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/ChatComponent;addPlayerMessage(Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/MessageSignature;Lnet/minecraft/client/multiplayer/chat/GuiMessageTag;)V"),
            index = 0)
    private Component century$prependHead(Component original) {
        try {
            GameProfile sender = century$sender;
            if (sender != null) {
                Component head = Component.object(new PlayerSprite(ResolvableProfile.createResolved(sender), true));
                return Component.empty().append(head).append(Component.literal("  ")).append(original);
            }
        } catch (Throwable ignored) {
            // fall through to the vanilla message
        }
        return original;
    }
}
