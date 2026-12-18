package com.mitchellmarx.stereoscopic.test.mixin;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.backend.opengl.GlStateManager;
import org.lwjgl.opengl.GL30C;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * MC 26.3's {@code copyTextureToBuffer} sets {@code glReadBuffer(GL_NONE)} on
 * its shared read FBO for a depth source and never sets it back for a color
 * source. Distant Horizons 3.4.1 reads the depth texture through it every
 * frame (crosshair depth for its zoom), so every later color readback
 * (screenshots) and color {@code copyTextureToTexture} blit reads nothing.
 * The harness screenshots would all be black; restore the color read buffer.
 */
@Mixin(targets = "com.mojang.renderpearl.backend.opengl.GlCommandEncoder", remap = false)
public abstract class MixinGlCommandEncoderReadBuffer {
    @Shadow @Final private int readFbo;

    @Inject(method = "copyTextureToBuffer(Lcom/mojang/renderpearl/api/textures/GpuTexture;Lcom/mojang/renderpearl/api/buffers/GpuBuffer;JLjava/lang/Runnable;IIIII)V", at = @At("HEAD"))
    private void stereoscopicTest$beforeReadback(GpuTexture source, GpuBuffer dest, long offset, Runnable callback,
                                                 int mip, int x, int y, int w, int h, CallbackInfo ci) {
        restoreColorReadBuffer(source);
    }

    @Inject(method = "copyTextureToTexture", at = @At("HEAD"))
    private void stereoscopicTest$beforeCopy(GpuTexture source, GpuTexture dest, int mip, int dx, int dy,
                                             int sx, int sy, int w, int h, CallbackInfo ci) {
        restoreColorReadBuffer(source);
    }

    @Unique
    private void restoreColorReadBuffer(GpuTexture source) {
        if (source.getFormat().hasDepthAspect()) return;
        GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, readFbo);
        GL30C.glReadBuffer(GL30C.GL_COLOR_ATTACHMENT0);
    }
}
