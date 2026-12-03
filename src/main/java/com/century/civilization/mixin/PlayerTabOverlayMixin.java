package com.century.civilization.mixin;

import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * WORKS ON: Minecraft 26.3, Fabric loader 0.16.10, Java 25.
 * Vanilla draws the face left of the name only when the server is in online mode.
 * Forcing true shows it always. The face comes from PlayerInfo.getSkin(), which our skin mixins already override.
 */
@Mixin(PlayerTabOverlay.class)
public abstract class PlayerTabOverlayMixin {
    @Redirect(method = "extractRenderState", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientPacketListener;onlineMode()Z"))
    private boolean century$alwaysShowFaces(ClientPacketListener listener) {
        return true;
    }
}
