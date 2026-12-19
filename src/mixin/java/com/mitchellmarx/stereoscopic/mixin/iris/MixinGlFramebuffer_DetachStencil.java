package com.mitchellmarx.stereoscopic.mixin.iris;

import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * DH's depth texture has no stencil. If Iris had attached Minecraft's combined depth-stencil
 * texture before, its stencil half stays attached and the framebuffer is incomplete. Detach it,
 * as Angelica 2.2 does. Needed by {@link MixinDHCompatInternal_DepthReattach}.
 */
@Mixin(value = GlFramebuffer.class, remap = false)
public abstract class MixinGlFramebuffer_DetachStencil {

    @Inject(method = "addDepthAttachmentBypass", at = @At("TAIL"))
    private void stereoscopic$detachStencil(int texture, CallbackInfo ci) {
        RenderSystem.framebufferTexture2D(((GlFramebuffer) (Object) this).getId(), GL30.GL_FRAMEBUFFER,
            GL30.GL_STENCIL_ATTACHMENT, GL11.GL_TEXTURE_2D, 0, 0);
    }
}
