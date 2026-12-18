package com.mitchellmarx.stereoscopic.mixin.iris;

import com.mitchellmarx.stereoscopic.Stereoscopic;
import com.mitchellmarx.stereoscopic.compat.iris.PerEyeRenderTargetHooks;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.targets.RenderTarget;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * Per-eye colortex for Iris 1.12. Every Iris consumer (framebuffer color
 * attachments, colortex samplers, images, the final pass's flip copy) reads a
 * {@link RenderTarget}'s textures lazily through {@code getTextureView}, so
 * keeping a RIGHT-eye texture set inside the same object and swapping it into
 * the live fields on an eye switch routes all of them to the active eye.
 *
 * <p>Iris's own lifecycle calls ({@code resize}, {@code enableStorage},
 * {@code destroy}) always run on the LEFT set; the RIGHT set is rebuilt or
 * closed around them.
 */
@Mixin(value = RenderTarget.class, remap = false)
public abstract class MixinRenderTarget implements PerEyeRenderTargetHooks.EyeAwareRenderTarget {

    @Shadow private GpuTexture mainGpuTexture;
    @Shadow private GpuTexture altGpuTexture;
    @Shadow private GpuTextureView mainView;
    @Shadow private GpuTextureView altView;
    @Shadow private GpuTextureView mainMipView;
    @Shadow private GpuTextureView altMipView;
    @Shadow private boolean mipmapsOnMain;
    @Shadow private boolean mipmapsOnAlt;
    @Shadow private int width;
    @Shadow private int height;

    @Shadow private void resizeGpuTextures(int width, int height) { throw new AssertionError(); }
    @Shadow private void closeGpuTextures() { throw new AssertionError(); }

    // The set that is NOT in the live fields (RIGHT while LEFT is live, and vice versa).
    @Unique private GpuTexture stereoscopic$otherMain;
    @Unique private GpuTexture stereoscopic$otherAlt;
    @Unique private GpuTextureView stereoscopic$otherMainView;
    @Unique private GpuTextureView stereoscopic$otherAltView;
    @Unique private GpuTextureView stereoscopic$otherMainMipView;
    @Unique private GpuTextureView stereoscopic$otherAltMipView;
    @Unique private boolean stereoscopic$otherMipsOnMain;
    @Unique private boolean stereoscopic$otherMipsOnAlt;
    @Unique private boolean stereoscopic$hasRight;
    @Unique private boolean stereoscopic$onRight;
    // Side to return to after an Iris lifecycle call forced LEFT.
    @Unique private boolean stereoscopic$wasOnRight;
    // LEFT main texture before the lifecycle call: unchanged means Iris did not reallocate.
    @Unique private GpuTexture stereoscopic$mainBefore;

    @Unique
    private void stereoscopic$swap() {
        GpuTexture t = mainGpuTexture; mainGpuTexture = stereoscopic$otherMain; stereoscopic$otherMain = t;
        t = altGpuTexture; altGpuTexture = stereoscopic$otherAlt; stereoscopic$otherAlt = t;
        GpuTextureView v = mainView; mainView = stereoscopic$otherMainView; stereoscopic$otherMainView = v;
        v = altView; altView = stereoscopic$otherAltView; stereoscopic$otherAltView = v;
        v = mainMipView; mainMipView = stereoscopic$otherMainMipView; stereoscopic$otherMainMipView = v;
        v = altMipView; altMipView = stereoscopic$otherAltMipView; stereoscopic$otherAltMipView = v;
        boolean b = mipmapsOnMain; mipmapsOnMain = stereoscopic$otherMipsOnMain; stereoscopic$otherMipsOnMain = b;
        b = mipmapsOnAlt; mipmapsOnAlt = stereoscopic$otherMipsOnAlt; stereoscopic$otherMipsOnAlt = b;
        stereoscopic$onRight = !stereoscopic$onRight;
    }

    @Override
    public void stereoscopic$allocRight() {
        if (stereoscopic$hasRight) return;
        if (stereoscopic$onRight) stereoscopic$swap();
        stereoscopic$swap(); // live fields now empty
        try {
            resizeGpuTextures(width, height);
            // New textures have undefined contents; temporal buffers (TAA
            // history, cloud accumulation) would blend that garbage forever.
            Iris.getRenderBackend().clearColors(List.of(mainView, altView), new Vector4f(0f));
            stereoscopic$hasRight = true;
        } finally {
            stereoscopic$swap(); // back to LEFT
        }
    }

    @Override
    public void stereoscopic$useEye(int eye) {
        if (!stereoscopic$hasRight) return;
        if ((eye == 1) != stereoscopic$onRight) stereoscopic$swap();
    }

    @Override
    public void stereoscopic$freeRight() {
        if (!stereoscopic$hasRight) return;
        if (!stereoscopic$onRight) stereoscopic$swap();
        try {
            closeGpuTextures();
        } finally {
            stereoscopic$swap();
            stereoscopic$hasRight = false;
        }
    }

    @Unique
    private void stereoscopic$enterLifecycle() {
        stereoscopic$wasOnRight = stereoscopic$onRight;
        if (stereoscopic$onRight) stereoscopic$swap();
        stereoscopic$mainBefore = mainGpuTexture;
    }

    @Unique
    private void stereoscopic$exitLifecycle() {
        GpuTexture before = stereoscopic$mainBefore;
        stereoscopic$mainBefore = null;
        if (!stereoscopic$hasRight) return;
        try {
            if (mainGpuTexture != before) {
                stereoscopic$freeRight();
                stereoscopic$allocRight();
            }
            if (stereoscopic$wasOnRight) stereoscopic$swap();
        } catch (Throwable t) {
            Stereoscopic.LOG.warn("Stereoscopic: RIGHT-eye colortex rebuild failed; that eye shares LEFT's textures", t);
            stereoscopic$hasRight = false;
        }
    }

    @Inject(method = "resize(II)V", at = @At("HEAD"))
    private void stereoscopic$resizeHead(int w, int h, CallbackInfo ci) { stereoscopic$enterLifecycle(); }

    @Inject(method = "resize(II)V", at = @At("RETURN"))
    private void stereoscopic$resizeReturn(int w, int h, CallbackInfo ci) { stereoscopic$exitLifecycle(); }

    @Inject(method = "enableStorage", at = @At("HEAD"))
    private void stereoscopic$storageHead(CallbackInfo ci) { stereoscopic$enterLifecycle(); }

    @Inject(method = "enableStorage", at = @At("RETURN"))
    private void stereoscopic$storageReturn(CallbackInfo ci) { stereoscopic$exitLifecycle(); }

    @Inject(method = "destroy", at = @At("HEAD"))
    private void stereoscopic$destroyHead(CallbackInfo ci) {
        try {
            stereoscopic$freeRight();
        } catch (Throwable t) {
            Stereoscopic.LOG.warn("Stereoscopic: RIGHT-eye colortex close failed; GPU textures leaked", t);
            if (stereoscopic$onRight) stereoscopic$swap();
            stereoscopic$hasRight = false;
        }
    }
}
