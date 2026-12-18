package com.mitchellmarx.stereoscopic.test.mixin;

import com.mitchellmarx.stereoscopic.core.StereoState;
import com.mitchellmarx.stereoscopic.test.StereoTestProbe;
import net.minecraft.client.gl.MappableRingBuffer;
import net.minecraft.client.render.CloudRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Records which cloud UBO ring-buffer slot each eye writes (issue #8). */
@Mixin(CloudRenderer.class)
public abstract class MixinCloudRendererProbe {
    @Shadow @Final private MappableRingBuffer cloudInfoBuffer;

    @Inject(method = "renderClouds(ILnet/minecraft/client/option/CloudRenderMode;FLnet/minecraft/util/math/Vec3d;JF)V", at = @At("TAIL"))
    private void stereoscopicTest$recordUboSlot(CallbackInfo ci) {
        StereoState s = StereoState.INSTANCE;
        if (!s.isActive()) return;
        StereoTestProbe.cloudUboWritten(s.getCurrentEye() == StereoState.Eye.LEFT, s.getCurrentEye() == StereoState.Eye.RIGHT, cloudInfoBuffer.getBlocking());
    }
}
