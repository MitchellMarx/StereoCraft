package com.mitchellmarx.stereoscopic.mixin.iris;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mitchellmarx.stereoscopic.core.StereoState;
import net.irisshaders.iris.compat.dh.DHCompatInternal;
import net.irisshaders.iris.shadows.ShadowRenderingState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Per-eye camera position for DH LODs drawn by shader-pack programs. Iris
 * computes each LOD buffer's {@code modelOffset} from the live main camera,
 * which stays mono (the per-eye loop only moves {@code CameraRenderState.pos}),
 * so DH terrain under shaders got the convergence shear but no eye separation.
 * The shadow pass keeps the mono position: one shadow map serves both eyes.
 */
@Mixin(value = DHCompatInternal.class, remap = false)
public abstract class MixinDHCompatInternal {

    @ModifyExpressionValue(method = {"renderTerrain", "renderGeneric"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;position()Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 stereoscopic$eyePosition(Vec3 pos) {
        if (ShadowRenderingState.areShadowsCurrentlyBeingRendered()) return pos;
        Vec3 offset = StereoState.INSTANCE.getEyeCameraOffset();
        return offset == Vec3.ZERO ? pos : pos.add(offset);
    }
}
