package com.mitchellmarx.stereoscopic.mixin.iris;

import com.mitchellmarx.stereoscopic.core.StereoState;
import net.irisshaders.iris.uniforms.buffer.UniformValues;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Force per-eye PER_FRAME uniform refresh WITHOUT bumping
 * {@code SystemTimeUniforms.COUNTER} between eye iters.
 *
 * <p><b>Why this replaces the COUNTER bump.</b> Iris's
 * {@code UniformValues.update(tick, frame)} only refreshes a PER_FRAME uniform
 * (matrices, camera position, viewport, etc.) when {@code frame} differs from
 * the frame it was last written for; programs pass {@code COUNTER}. Without
 * a per-eye trigger the RIGHT eye would re-use the LEFT eye's uploaded
 * matrices and camera position, breaking stereo entirely.
 *
 * <p>The previous fix was to bump {@code COUNTER} between iters. That worked
 * for matrices, but {@code COUNTER} also drives the shader-visible
 * {@code frameCounter} uniform — Complementary's lib/common.glsl reads
 * {@code framemod2}, {@code framemod4}, {@code framemod8}, {@code framemod600}
 * and uses {@code goldenRatio * mod(float(frameCounter), 3600.0)} as the dither
 * salt for reflection / SSPT / SSAO noise. With the COUNTER bump, LEFT sees
 * {@code K} and RIGHT sees {@code K+1} every frame — every dither / per-pixel
 * stochastic decision falls on opposite sides of its branch on the two eyes,
 * producing per-eye intensity divergence that accumulates through the deferred
 * lighting chain even with TAA, reflections, and voxel lighting all off (the
 * dither sites live in the always-on dither / lightmap / fog blocks). Visible
 * as the persistent right-eye wash-out the user reported across every preset.
 *
 * <p><b>This mixin's mechanism.</b> Offset the {@code frame} key Iris
 * compares (not the shader-visible {@code frameCounter}) on the RIGHT eye, so
 * each eye's first update refreshes PER_FRAME values once and later updates
 * in the same eye reuse them.
 *
 * <p><b>Pairs with removing the COUNTER bump</b> in
 * {@link com.mitchellmarx.stereoscopic.compat.iris.PerEyeRenderTargetHooks#irisStartFrameBetweenEyes}.
 * Both pieces must change together — leaving the bump in would re-introduce
 * the per-eye {@code frameCounter} divergence even with this mixin in place.
 */
@Mixin(value = UniformValues.class, remap = false)
public abstract class MixinUniformValues {

    // COUNTER stays below 720720 and FrameUniforms' upload count far below
    // this, so a RIGHT-eye key never equals a LEFT-eye one.
    @Unique private static final long STEREOSCOPIC$RIGHT_EYE_FRAME_KEY = 1L << 40;

    @ModifyVariable(method = "update(JJ)V", at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private long stereoscopic$perEyeFrameKey(long frame) {
        StereoState s = StereoState.INSTANCE;
        if (!s.isActive() || !s.isInWorldPass()) return frame;
        return s.currentEyeIndex() == 1 ? frame + STEREOSCOPIC$RIGHT_EYE_FRAME_KEY : frame;
    }
}
