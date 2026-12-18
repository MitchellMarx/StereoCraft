package com.mitchellmarx.stereoscopic.mixin.iris;

import com.mitchellmarx.stereoscopic.Stereoscopic;
import com.mitchellmarx.stereoscopic.compat.iris.PerEyeRenderTargetHooks;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.irisshaders.iris.gl.texture.DepthBufferFormat;
import net.irisshaders.iris.shaderpack.properties.PackDirectives;
import net.irisshaders.iris.shaderpack.properties.PackRenderTargetDirectives;
import net.irisshaders.iris.targets.RenderFramebuffer;
import net.irisshaders.iris.targets.RenderTarget;
import net.irisshaders.iris.targets.RenderTargets;
import com.mojang.renderpearl.backend.opengl.GlTexture;
import org.joml.Vector2i;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Per-eye Iris {@link RenderTargets}. Each colortex {@link RenderTarget} holds
 * a RIGHT-eye texture set ({@link MixinRenderTarget}) that an eye switch swaps
 * in; for each Iris-owned intermediate depth texture ({@code noTranslucents},
 * {@code noHand}) we maintain a sibling {@link GpuTexture} and swap the field
 * and its destination framebuffer's depth attachment.
 *
 * <p>Allocation failure downgrades to single-bank operation; the mixin config
 * also sets {@code required: false} as a final safety net.
 */
@Mixin(value = RenderTargets.class, remap = false)
public abstract class MixinRenderTargets implements PerEyeRenderTargetHooks.EyeAwareRenderTargets {

    @Shadow @Final private RenderTarget[] targets;
    @Shadow @Final private RenderFramebuffer noTranslucentsDestFb;
    @Shadow @Final private RenderFramebuffer noHandDestFb;
    @Shadow private GpuTexture noTranslucents;
    @Shadow private GpuTexture noHand;
    @Shadow private GpuTexture currentDepthTexture;
    @Shadow private DepthBufferFormat currentDepthFormat;
    @Shadow private int cachedWidth;
    @Shadow private int cachedHeight;
    @Shadow private int cachedDepthBufferVersion;

    // Originals stay tracked so Iris's destroy/resize calls hit the LEFT-bank
    // texture regardless of which eye was active when the lifecycle fired.
    @Unique private GpuTexture stereoscopic$leftNoTranslucents;
    @Unique private GpuTexture stereoscopic$leftNoHand;
    @Unique private GpuTexture stereoscopic$rightNoTranslucents;
    @Unique private GpuTexture stereoscopic$rightNoHand;
    @Unique private int stereoscopic$activeEye = 0;
    @Unique private boolean stereoscopic$enabled = false;
    // Whether the depth fields were on RIGHT at resizeIfNeeded entry.
    @Unique private boolean stereoscopic$resizeFieldWasOnRight = false;
    // Main depth texture bound before the current resizeIfNeeded body ran.
    @Unique private GpuTexture stereoscopic$depthBeforeResize;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void stereoscopic$allocSiblingBank(int width, int height, GpuTexture depthTexture,
                                                int depthBufferVersion,
                                                DepthBufferFormat depthFormat,
                                                Int2ObjectMap<PackRenderTargetDirectives.RenderTargetSettings> renderTargets,
                                                PackDirectives packDirectives, CallbackInfo ci) {
        if (PerEyeRenderTargetHooks.wantedEyeCount() != 2) return;
        try {
            // Iris's ctor calls createFramebufferWritingToMain({0}) before our
            // RETURN inject, which populates targets[0] via getOrCreate(0).
            for (RenderTarget rt : targets) {
                if (rt != null) ((PerEyeRenderTargetHooks.EyeAwareRenderTarget) rt).stereoscopic$allocRight();
            }

            stereoscopic$leftNoTranslucents = noTranslucents;
            stereoscopic$leftNoHand          = noHand;
            stereoscopic$rightNoTranslucents = stereoscopic$createDepthSibling("Depth / Opaque (eye R)");
            stereoscopic$rightNoHand          = stereoscopic$createDepthSibling("Depth / Before Hand (eye R)");

            stereoscopic$enabled = true;
            PerEyeRenderTargetHooks.registerActiveTargets(this);
            Stereoscopic.LOG.info("Iris stereo bank allocated ({} colortex slots, +noTrans+noHand), cached={}x{}", targets.length, cachedWidth, cachedHeight);
        } catch (Throwable t) {
            stereoscopic$dropSiblingBank("alloc failed", t);
        }
    }

    // Colortex slots populate lazily on first getOrCreate; give each its
    // RIGHT set on creation, on the eye currently being rendered.
    @Inject(method = "create", at = @At("RETURN"))
    private void stereoscopic$mirrorCreate(int index, CallbackInfo ci) {
        if (!stereoscopic$enabled) return;
        try {
            PerEyeRenderTargetHooks.EyeAwareRenderTarget rt = (PerEyeRenderTargetHooks.EyeAwareRenderTarget) targets[index];
            rt.stereoscopic$allocRight();
            rt.stereoscopic$useEye(stereoscopic$activeEye);
        } catch (Throwable t) {
            Stereoscopic.LOG.warn("Stereoscopic: mirror of colortex {} failed; eye sync may be wrong on RIGHT eye", index, t);
        }
    }

    @Unique
    private GpuTexture stereoscopic$createDepthSibling(String name) {
        // Iris 1.11: DepthBufferFormat converts itself (mojangDepthFormat was
        // dropped from IrisPlatformHelpers).
        GpuFormat fmt = currentDepthFormat.toMojang();
        // Match Iris's constructor: usage=5, mipLevels=1, layers=1.
        return RenderSystem.getDevice().createTexture(name, 5, fmt, cachedWidth, cachedHeight, 1, 1);
    }

    @Override
    public int stereoscopic$getActiveEye() {
        return stereoscopic$activeEye;
    }

    @Override
    public void stereoscopic$setActiveEye(int eyeIndex) {
        if (!stereoscopic$enabled) return;
        if (eyeIndex < 0) eyeIndex = 0; else if (eyeIndex > 1) eyeIndex = 1;
        if (eyeIndex == stereoscopic$activeEye) return;
        for (RenderTarget rt : targets) {
            if (rt != null) ((PerEyeRenderTargetHooks.EyeAwareRenderTarget) rt).stereoscopic$useEye(eyeIndex);
        }
        stereoscopic$applyDepthEye(eyeIndex);
        stereoscopic$activeEye = eyeIndex;
    }

    @Unique
    private void stereoscopic$applyDepthEye(int eyeIndex) {
        // depthSourceFb reads MC's main-FB depth which is shared across eyes.
        // Field swap so copyPreTranslucentDepth()/copyPreHandDepth() write the
        // active eye's texture; the destination framebuffers' depth views back
        // depthtex1/depthtex2 (IrisSamplers resolves them lazily per bind).
        // Originals stay in stereoscopic$left* and get restored before destroy/
        // resize so Iris's in-place lifecycle calls hit the LEFT-bank texture.
        noTranslucents = (eyeIndex == 0) ? stereoscopic$leftNoTranslucents : stereoscopic$rightNoTranslucents;
        noHand          = (eyeIndex == 0) ? stereoscopic$leftNoHand          : stereoscopic$rightNoHand;
        noTranslucentsDestFb.addDepthAttachment(noTranslucents);
        noHandDestFb.addDepthAttachment(noHand);
    }

    /**
     * resizeIfNeeded body close()s the current noTranslucents/noHand and
     * reassigns fresh textures on a real resize. Restore fields to LEFT before
     * the body runs — otherwise it closes the RIGHT-bank texture and leaks the
     * LEFT one. Do NOT mutate {@link #stereoscopic$activeEye} here; this is
     * called from beginLevelRendering inside both eye iterations.
     */
    @Inject(method = "resizeIfNeeded", at = @At("HEAD"))
    private void stereoscopic$resizeHead(int newDepthBufferVersion,
                                          GpuTexture newDepthTextureId,
                                          int newWidth, int newHeight,
                                          DepthBufferFormat newDepthFormat,
                                          PackDirectives packDirectives,
                                          CallbackInfoReturnable<Boolean> cir) {
        if (!stereoscopic$enabled) return;
        stereoscopic$depthBeforeResize = currentDepthTexture;
        stereoscopic$resizeFieldWasOnRight =
            (noTranslucents == stereoscopic$rightNoTranslucents)
            || (noHand == stereoscopic$rightNoHand);
        if (stereoscopic$leftNoTranslucents != null) noTranslucents = stereoscopic$leftNoTranslucents;
        if (stereoscopic$leftNoHand          != null) noHand          = stereoscopic$leftNoHand;

        // Force a main-depth rebind when the incoming depth texture differs
        // from currentDepthTexture by GL ID. Iris's body rebinds only when
        // newDepthBufferVersion != cachedDepthBufferVersion — but
        // iris$depthBufferVersion is a per-Framebuffer increment counter, not
        // a texture-identity check. Two distinct GpuTextures can carry the
        // same counter (scratch starts at 1; real main is 1 after a startup
        // resize), so currentDepthTexture can stay pointed at a stale texture
        // when the bound MC FB switches. Symptom: depthtex0 samples stale
        // depth, Complementary's volumetric clouds (deferred1.glsl) read z=1
        // for every pixel and the cloud march overdraws solid geometry.
        try {
            int incomingGl = stereoscopic$glId(newDepthTextureId);
            int currentGl = stereoscopic$glId(currentDepthTexture);
            if (incomingGl != 0 && incomingGl != currentGl) {
                cachedDepthBufferVersion = newDepthBufferVersion ^ 0x7FFFFFFF;
            }
        } catch (Throwable t) {
            Stereoscopic.LOG.warn("[stereo] depth-rebind guard failed", t);
        }
    }

    /**
     * On a main-depth change Iris re-attaches the new main depth to every owned
     * framebuffer that has a depth attachment, including the DH gbuffer
     * framebuffers, which carry DH's own depth texture. The first eye pass
     * after stereo is enabled is such a change (the scratch target's depth
     * replaces the window's), so DH LODs would then test against and write
     * into the vanilla depth buffer and overdraw vanilla terrain and entities.
     * Re-attach only framebuffers that were on the previous main depth.
     */
    @WrapOperation(method = "resizeIfNeeded",
        at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/targets/RenderFramebuffer;addDepthAttachment(Lcom/mojang/renderpearl/api/textures/GpuTexture;)V"))
    private void stereoscopic$keepForeignDepth(RenderFramebuffer framebuffer, GpuTexture texture, Operation<Void> original,
                                                @Local(argsOnly = true) GpuTexture newDepthTextureId) {
        if (stereoscopic$enabled && texture == newDepthTextureId
            && framebuffer.getDepthView() != null
            && framebuffer.getDepthView().texture() != stereoscopic$depthBeforeResize) {
            return;
        }
        original.call(framebuffer, texture);
    }

    @Unique
    private static int stereoscopic$glId(GpuTexture tex) {
        if (tex == null) return 0;
        // Direct cast — survives Loom intermediary remap. Reflection by yarn
        // name would silently fail in production.
        if (tex instanceof GlTexture gl) return gl.glId();
        Stereoscopic.LOG.warn("[stereo] glId extraction failed for non-GlTexture {}; depth-rebind guard skipped",
            tex.getClass().getName());
        return 0;
    }

    @Inject(method = "resizeIfNeeded", at = @At("RETURN"))
    private void stereoscopic$onResize(int newDepthBufferVersion,
                                        GpuTexture newDepthTextureId,
                                        int newWidth, int newHeight,
                                        DepthBufferFormat newDepthFormat,
                                        PackDirectives packDirectives,
                                        CallbackInfoReturnable<Boolean> cir) {
        if (!stereoscopic$enabled) return;
        // Iris recreates the depth copies on a size OR depth-format change but
        // returns only sizeChanged, so compare the texture itself.
        boolean depthRecreated = noTranslucents != stereoscopic$leftNoTranslucents;
        if (!depthRecreated) {
            // Common case: no resize. Restore field state from HEAD entry.
            if (stereoscopic$resizeFieldWasOnRight) {
                if (stereoscopic$rightNoTranslucents != null) noTranslucents = stereoscopic$rightNoTranslucents;
                if (stereoscopic$rightNoHand          != null) noHand          = stereoscopic$rightNoHand;
            }
            return;
        }
        try {
            // Body close()'d the LEFT-bank texture (HEAD restored the field) and
            // assigned fresh ones — re-snapshot before destroying RIGHT siblings.
            stereoscopic$leftNoTranslucents = noTranslucents;
            stereoscopic$leftNoHand          = noHand;

            stereoscopic$closeQuietly(stereoscopic$rightNoTranslucents);
            stereoscopic$closeQuietly(stereoscopic$rightNoHand);
            stereoscopic$rightNoTranslucents = stereoscopic$createDepthSibling("Depth / Opaque (eye R)");
            stereoscopic$rightNoHand          = stereoscopic$createDepthSibling("Depth / Before Hand (eye R)");

            // The body attached the new LEFT depth textures; colortex targets
            // already kept their eye (MixinRenderTarget).
            if (stereoscopic$activeEye == 1) stereoscopic$applyDepthEye(1);
        } catch (Throwable t) {
            stereoscopic$dropSiblingBank("resize failed", t);
        }
    }

    @Inject(method = "destroy", at = @At("HEAD"))
    private void stereoscopic$destroySiblingBank(CallbackInfo ci) {
        PerEyeRenderTargetHooks.unregisterActiveTargets(this);
        if (!stereoscopic$enabled) return;
        // Iris's destroy() calls noTranslucents.destroy()/noHand.destroy() on
        // the field directly; restore to LEFT so it closes the LEFT bank. We
        // close RIGHT siblings ourselves below.
        if (stereoscopic$leftNoTranslucents != null) noTranslucents = stereoscopic$leftNoTranslucents;
        if (stereoscopic$leftNoHand          != null) noHand          = stereoscopic$leftNoHand;
        // Colortex RIGHT sets close in MixinRenderTarget's destroy hook.
        stereoscopic$closeQuietly(stereoscopic$rightNoTranslucents);
        stereoscopic$closeQuietly(stereoscopic$rightNoHand);
        stereoscopic$leftNoTranslucents = null;
        stereoscopic$leftNoHand = null;
        stereoscopic$rightNoTranslucents = null;
        stereoscopic$rightNoHand = null;
        stereoscopic$enabled = false;
    }

    @Unique
    private void stereoscopic$dropSiblingBank(String why, Throwable t) {
        Stereoscopic.LOG.warn("Stereoscopic: Iris sibling bank dropped ({}); falling back to single-bank", why, t);
        PerEyeRenderTargetHooks.unregisterActiveTargets(this);
        if (stereoscopic$leftNoTranslucents != null) noTranslucents = stereoscopic$leftNoTranslucents;
        if (stereoscopic$leftNoHand          != null) noHand          = stereoscopic$leftNoHand;
        for (RenderTarget rt : targets) {
            if (rt == null) continue;
            try { ((PerEyeRenderTargetHooks.EyeAwareRenderTarget) rt).stereoscopic$freeRight(); }
            catch (Throwable dt) { Stereoscopic.LOG.warn("[stereo] right-eye colortex close during drop failed; GPU texture leaked", dt); }
        }
        stereoscopic$closeQuietly(stereoscopic$rightNoTranslucents);
        stereoscopic$closeQuietly(stereoscopic$rightNoHand);
        stereoscopic$leftNoTranslucents = null;
        stereoscopic$leftNoHand = null;
        stereoscopic$rightNoTranslucents = null;
        stereoscopic$rightNoHand = null;
        stereoscopic$enabled = false;
    }

    @Unique
    private static void stereoscopic$closeQuietly(GpuTexture tex) {
        if (tex == null) return;
        try { tex.close(); }
        catch (Throwable t) { Stereoscopic.LOG.warn("[stereo] depth-sibling close failed; GPU texture leaked", t); }
    }
}
