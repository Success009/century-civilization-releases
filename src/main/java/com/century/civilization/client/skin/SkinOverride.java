package com.century.civilization.client.skin;

import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;

/** Swaps in a skin and cape uploaded to the Century web server. Fail-soft: returns the vanilla skin whenever anything is missing. */
public final class SkinOverride {
    private SkinOverride() {}

    public static PlayerSkin apply(PlayerSkin vanilla, String name) {
        try {
            if (vanilla == null || name == null || name.isEmpty()) return vanilla;
            SkinTextures.requestLazy(name);
            Identifier tex = SkinTextures.texture(name);
            Identifier capeTex = SkinTextures.cape(name);
            if (tex == null && capeTex == null) return vanilla;

            ClientAsset.Texture body = vanilla.body();
            PlayerModelType model = vanilla.model();
            boolean changed = false;
            if (tex != null && !(vanilla.body() != null && tex.equals(vanilla.body().texturePath()))) {
                body = new ClientAsset.ResourceTexture(tex, tex);
                model = SkinTextures.isSlim(name) ? PlayerModelType.SLIM : PlayerModelType.WIDE;
                changed = true;
            }
            ClientAsset.Texture cape = vanilla.cape();
            if (capeTex != null && !(vanilla.cape() != null && capeTex.equals(vanilla.cape().texturePath()))) {
                cape = new ClientAsset.ResourceTexture(capeTex, capeTex);
                changed = true;
            }
            if (!changed) return vanilla;
            return new PlayerSkin(body, cape, vanilla.elytra(), model, vanilla.secure());
        } catch (Throwable t) {
            return vanilla;
        }
    }
}
