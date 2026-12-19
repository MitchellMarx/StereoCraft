package com.mitchellmarx.stereoscopic.mixin.dh;

import com.mitchellmarx.stereoscopic.core.StereoState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Distant Horizons derives its camera position by inverting the view matrix, which already holds
 * the eye offset, and then draws the LODs with that same matrix. The offset counts twice and
 * distant terrain gets double the eye separation of vanilla terrain. Give DH the mono position;
 * the matrix still supplies the offset.
 *
 * <p>Targets the vector constructor call in the return: the class was renamed between
 * DH alpha19 and 3.4, so the constructor is matched by descriptor only.
 */
@Pseudo
@Mixin(targets = "com.seibel.distanthorizons.common.wrappers.minecraft.MinecraftRenderWrapper", remap = false)
public abstract class MixinMinecraftRenderWrapper_MonoCamera {

    @ModifyArg(method = "getCameraExactPosition", at = @At(value = "INVOKE", target = "<init>(DDD)V"), index = 0)
    private double stereoscopic$monoX(double x) { return x + StereoState.INSTANCE.getEyeToMono(0); }

    @ModifyArg(method = "getCameraExactPosition", at = @At(value = "INVOKE", target = "<init>(DDD)V"), index = 1)
    private double stereoscopic$monoY(double y) { return y + StereoState.INSTANCE.getEyeToMono(1); }

    @ModifyArg(method = "getCameraExactPosition", at = @At(value = "INVOKE", target = "<init>(DDD)V"), index = 2)
    private double stereoscopic$monoZ(double z) { return z + StereoState.INSTANCE.getEyeToMono(2); }
}
