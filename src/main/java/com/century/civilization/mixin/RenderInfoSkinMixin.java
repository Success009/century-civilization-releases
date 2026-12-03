package com.century.civilization.mixin;

import com.century.civilization.client.skin.SkinOverride;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.renderer.PlayerSkinRenderCache;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Chat heads (and any other PlayerSkinRenderCache user): swaps the Century skin into the render info.
 * Never throws. The info is cached by vanilla, so a skin that arrives late shows after the cache entry expires.
 */
@Mixin(PlayerSkinRenderCache.RenderInfo.class)
public abstract class RenderInfoSkinMixin {
    @Shadow @Final @Mutable private PlayerSkin playerSkin;
    @Shadow @Final private GameProfile gameProfile;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void century$overrideSkin(CallbackInfo ci) {
        try {
            if (gameProfile == null || playerSkin == null) return;
            this.playerSkin = SkinOverride.apply(this.playerSkin, gameProfile.name());
        } catch (Throwable ignored) {
        }
    }
}
