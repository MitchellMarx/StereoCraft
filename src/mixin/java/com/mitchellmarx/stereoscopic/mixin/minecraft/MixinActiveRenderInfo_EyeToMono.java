package com.mitchellmarx.stereoscopic.mixin.minecraft;

import com.mitchellmarx.stereoscopic.core.StereoState;
import net.minecraft.client.renderer.ActiveRenderInfo;
import net.minecraft.entity.player.EntityPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.FloatBuffer;

/** Records the eye's world-space offset at the point where Distant Horizons captures its matrices. */
@Mixin(ActiveRenderInfo.class)
public abstract class MixinActiveRenderInfo_EyeToMono {

    @Shadow private static FloatBuffer modelview;

    @Inject(method = "updateRenderInfo", at = @At("TAIL"))
    private static void stereoscopic$captureEyeToMono(EntityPlayer player, boolean mirrored, CallbackInfo ci) {
        // Row 0 of the column-major view matrix = camera right in world space.
        StereoState.INSTANCE.captureEyeToMono(modelview.get(0), modelview.get(4), modelview.get(8));
    }
}
