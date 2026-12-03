package com.century.civilization.mixin;

import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.contextualbar.LocatorBar;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.waypoints.PartialTickSupplier;
import net.minecraft.world.waypoints.TrackedWaypoint;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * WORKS ON: Minecraft 26.3, Fabric loader 0.16.10, Java 25.
 * Replaces the locator bar dot of a player waypoint with that player's face (skin or default skin).
 * The lambda gets no waypoint into the redirect, so HEAD stores it in a static (render thread only).
 */
@Mixin(LocatorBar.class)
public abstract class LocatorBarMixin {
    private static TrackedWaypoint century$current;

    @Inject(method = "lambda$extractRenderState$1", at = @At("HEAD"))
    private void century$remember(Entity entity, Level level, PartialTickSupplier ticks,
                                  GuiGraphicsExtractor g, int y, TrackedWaypoint waypoint, CallbackInfo ci) {
        century$current = waypoint;
    }

    @Redirect(method = "lambda$extractRenderState$1", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite(Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIIII)V"))
    private void century$faceInsteadOfDot(GuiGraphicsExtractor g, RenderPipeline pipeline, Identifier sprite,
                                          int x, int y, int w, int h, int color) {
        try {
            TrackedWaypoint wp = century$current;
            if (wp != null) {
                java.util.UUID uuid = wp.id().left().orElse(null);
                ClientPacketListener conn = Minecraft.getInstance().getConnection();
                PlayerInfo info = (uuid != null && conn != null) ? conn.getPlayerInfo(uuid) : null;
                if (info != null) {
                    PlayerFaceExtractor.extractRenderState(g, info.getSkin(), x, y, w);
                    return;
                }
            }
        } catch (Throwable ignored) {
            // fall through to the vanilla dot
        }
        g.blitSprite(pipeline, sprite, x, y, w, h, color);
    }
}
