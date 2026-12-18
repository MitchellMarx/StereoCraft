package com.mitchellmarx.stereoscopic.test.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.world.debug.gizmo.GizmoDrawing;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fabric's takeScreenshot calls render() itself, outside the gizmo collector
 * MinecraftClient.render opens around it, so debug shapes (hitboxes) never
 * reach a screenshot. Open the same collector here.
 */
@Mixin(GameRenderer.class)
public abstract class MixinGameRendererGizmoScope {
    @Unique private GizmoDrawing.CollectorScope stereoscopicTest$gizmoScope;

    @Inject(method = "render(Lnet/minecraft/client/render/RenderTickCounter;Z)V", at = @At("HEAD"))
    private void stereoscopicTest$openGizmoScope(RenderTickCounter tickCounter, boolean tick, CallbackInfo ci) {
        stereoscopicTest$gizmoScope = MinecraftClient.getInstance().worldRenderer.startDrawingGizmos();
    }

    @Inject(method = "render(Lnet/minecraft/client/render/RenderTickCounter;Z)V", at = @At("RETURN"))
    private void stereoscopicTest$closeGizmoScope(RenderTickCounter tickCounter, boolean tick, CallbackInfo ci) {
        if (stereoscopicTest$gizmoScope != null) stereoscopicTest$gizmoScope.close();
        stereoscopicTest$gizmoScope = null;
    }
}
