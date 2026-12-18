package com.mitchellmarx.stereoscopic.test.mixin;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.gizmos.Gizmos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fabric's takeScreenshot calls extract() and render() itself, outside the
 * gizmo collector Minecraft.runTick opens around extraction, so debug shapes
 * (hitboxes) never reach a screenshot. Open the same collector here.
 */
@Mixin(GameRenderer.class)
public abstract class MixinGameRendererGizmoScope {
    @Unique private Gizmos.TemporaryCollection stereoscopicTest$gizmoScope;

    @Inject(method = "extract(Lnet/minecraft/client/DeltaTracker;Z)V", at = @At("HEAD"))
    private void stereoscopicTest$openGizmoScope(DeltaTracker deltaTracker, boolean advanceGameTime, CallbackInfo ci) {
        stereoscopicTest$gizmoScope = Minecraft.getInstance().levelExtractor.collectPerFrameMainThreadGizmos();
    }

    @Inject(method = "extract(Lnet/minecraft/client/DeltaTracker;Z)V", at = @At("RETURN"))
    private void stereoscopicTest$closeGizmoScope(DeltaTracker deltaTracker, boolean advanceGameTime, CallbackInfo ci) {
        if (stereoscopicTest$gizmoScope != null) stereoscopicTest$gizmoScope.close();
        stereoscopicTest$gizmoScope = null;
    }
}
