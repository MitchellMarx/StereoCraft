package com.mitchellmarx.stereoscopic.mixin.iris;

import net.coderbot.iris.compat.dh.DHCompatInternal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * When the main depth buffer changes (as it does when stereo swaps in the scratch framebuffer),
 * Iris attaches it to every framebuffer it owns, the DH ones included. Angelica 2.1 only attaches
 * DH's depth again if DH's texture id changed, so DH keeps clearing and drawing into Minecraft's
 * depth buffer, and distant terrain covers entities. Angelica 2.2 resets the stored id here.
 */
@Mixin(value = DHCompatInternal.class, remap = false)
public abstract class MixinDHCompatInternal_DepthReattach {

    @Shadow private int storedDepthTex;

    @Inject(
        method = "reconnectDHTextures",
        at = @At(
            value = "INVOKE",
            target = "Lnet/coderbot/iris/compat/dh/DHCompatInternal;createDepthTex(II)V",
            shift = At.Shift.AFTER
        )
    )
    private void stereoscopic$forceReattach(int depthTex, CallbackInfo ci) {
        this.storedDepthTex = -1;
    }
}
