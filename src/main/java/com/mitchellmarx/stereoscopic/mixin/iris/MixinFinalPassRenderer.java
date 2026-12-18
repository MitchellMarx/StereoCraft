package com.mitchellmarx.stereoscopic.mixin.iris;

import com.mitchellmarx.stereoscopic.Stereoscopic;
import com.mitchellmarx.stereoscopic.compat.iris.PerEyeRenderTargetHooks;
import com.mitchellmarx.stereoscopic.core.StereoState;
import com.mitchellmarx.stereoscopic.render.PerEyeRenderer;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.irisshaders.iris.pipeline.FinalPassRenderer;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;


/**
 * Per-eye final-pass blit via Iris-internal scratch GpuTexture (Angelica step 7
 * port). Substituting the final program's draw target sends Iris's final.fsh writes
 * into our scratch at full bank dims; we then {@code glBlitFramebuffer} scratch
 * into the destination.
 *
 * <p>Destination depends on whether the outer-scratch (per-eye FB substitution)
 * is active:
 * <ul>
 *   <li>Outer scratch active: blit full-extent into outer scratch; the outer
 *       MixinGameRenderer wrap squishes to the eye-half. Blitting into the
 *       eye-half here would double-squish.</li>
 *   <li>Outer scratch inactive (defensive): blit straight into MC main FB at
 *       the eye-half rect.</li>
 * </ul>
 *
 * <p>Earlier attempts that just played with scissor + viewport on MC main FB
 * failed because final.fsh's varying {@code texCoord} samples colortex 0..1
 * regardless of viewport — full eye view squished into eye-half visible only
 * on RIGHT; LEFT bank's colortex ended up empty/junk through interference
 * between Iris's {@code iris$setCustomPass} rebinds and our per-eye colortex
 * rebinds during composite.
 */
@Mixin(value = FinalPassRenderer.class, remap = false)
public abstract class MixinFinalPassRenderer {

    @Unique private GpuTexture stereoscopic$scratchTex;
    @Unique private GpuTextureView stereoscopic$scratchView;
    @Unique private int stereoscopic$scratchFbo = 0;
    @Unique private int stereoscopic$scratchW = -1;
    @Unique private int stereoscopic$scratchH = -1;
    @Unique private boolean stereoscopic$pendingBlit = false;

    @Unique
    private void stereoscopic$ensureScratch(int w, int h) {
        if (stereoscopic$scratchTex != null && stereoscopic$scratchW == w && stereoscopic$scratchH == h) return;
        if (stereoscopic$scratchFbo != 0) {
            GL30.glDeleteFramebuffers(stereoscopic$scratchFbo);
            stereoscopic$scratchFbo = 0;
        }
        if (stereoscopic$scratchView != null) {
            try { stereoscopic$scratchView.close(); }
            catch (Throwable t) { Stereoscopic.LOG.warn("[final-pass] scratch TextureView close failed; GPU view leaked", t); }
            stereoscopic$scratchView = null;
        }
        if (stereoscopic$scratchTex != null) {
            try { stereoscopic$scratchTex.close(); }
            catch (Throwable t) { Stereoscopic.LOG.warn("[final-pass] scratch GpuTexture close failed; GPU texture leaked", t); }
            stereoscopic$scratchTex = null;
        }
        stereoscopic$scratchTex = RenderSystem.getDevice().createTexture(
            () -> "stereoscopic-final-scratch",
            // USAGE_COPY_DST | USAGE_COPY_SRC | USAGE_TEXTURE_BINDING | USAGE_RENDER_ATTACHMENT
            1 | 2 | 4 | 8,
            GpuFormat.RGBA8_UNORM,
            w, h, 1, 1);
        stereoscopic$scratchView = RenderSystem.getDevice().createTextureView(stereoscopic$scratchTex);
        stereoscopic$scratchW = w;
        stereoscopic$scratchH = h;
        int texId = stereoscopic$extractGlId(stereoscopic$scratchTex);
        stereoscopic$scratchFbo = GL30.glGenFramebuffers();
        int prevDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int prevRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, stereoscopic$scratchFbo);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texId, 0);
        int status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDraw);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
        if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
            Stereoscopic.LOG.warn("[scratch] final-pass scratch FBO incomplete: status=0x{} dims=({}x{})",
                Integer.toHexString(status), w, h);
        }
    }

    @Unique
    private static int stereoscopic$extractGlId(GpuTexture tex) {
        if (tex instanceof com.mojang.renderpearl.backend.opengl.GlTexture gl) return gl.glId();
        Stereoscopic.LOG.warn("[final-pass] glId extraction failed for non-GlTexture {}; scratch will not bind",
            tex.getClass().getName());
        return 0;
    }

    // Iris 1.12: the final (or fallback) program draws into
    // List.of(main.getColorTextureView()); there is no direct
    // createRenderPass call or no-final.fsh copy path any more.
    @ModifyArg(
        method = "renderFinalPass",
        at = @At(value = "INVOKE",
                 target = "Lnet/irisshaders/iris/pipeline/programs/CompositeProgram;draw(Ljava/util/List;Lnet/irisshaders/iris/gl/framebuffer/ViewportData;JJ)V",
                 remap = false),
        index = 0
    )
    private List<GpuTextureView> stereoscopic$substituteDrawTarget(List<GpuTextureView> targets) {
        if (!stereoscopic$eyeActive() || targets.size() != 1) return targets;
        GpuTextureView view = targets.get(0);
        stereoscopic$ensureScratch(view.getWidth(0), view.getHeight(0));
        stereoscopic$pendingBlit = true;
        return List.of(stereoscopic$scratchView);
    }

    @Inject(method = "renderFinalPass", at = @At("RETURN"))
    private void stereoscopic$blitScratchToMainFb(CallbackInfo ci) {
        if (!stereoscopic$pendingBlit) return;
        stereoscopic$pendingBlit = false;
        if (!stereoscopic$eyeActive()) return;
        StereoState s = StereoState.INSTANCE;
        // Goes through GameRenderer.mainRenderTarget() so the outer-scratch
        // substitution (MixinGameRenderer HEAD inject) still applies here.
        RenderTarget destFb = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        if (destFb == null || destFb.getColorTexture() == null) return;
        int destTexId = stereoscopic$extractGlId(destFb.getColorTexture());
        if (destTexId == 0 || stereoscopic$scratchFbo == 0) return;

        boolean outerScratchActive = PerEyeRenderer.isScratchFbActive();
        int dstX0, dstY0, dstX1, dstY1;
        if (outerScratchActive) {
            dstX0 = 0;
            dstY0 = 0;
            dstX1 = destFb.width;
            dstY1 = destFb.height;
        } else {
            dstX0 = s.getEyeVpX();
            dstY0 = s.getEyeVpY();
            dstX1 = dstX0 + s.getEyeVpW();
            dstY1 = dstY0 + s.getEyeVpH();
        }

        int prevDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int prevRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int drawFbo = GL30.glGenFramebuffers();
        try {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFbo);
            GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL11.GL_TEXTURE_2D, destTexId, 0);
            GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
            int drawStatus = GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, stereoscopic$scratchFbo);
            GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
            boolean wasScissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
            if (wasScissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
            if (drawStatus == GL30.GL_FRAMEBUFFER_COMPLETE) {
                int filter = (stereoscopic$scratchW == (dstX1 - dstX0) &&
                              stereoscopic$scratchH == (dstY1 - dstY0))
                    ? GL11.GL_NEAREST : GL11.GL_LINEAR;
                GL30.glBlitFramebuffer(
                    0, 0, stereoscopic$scratchW, stereoscopic$scratchH,
                    dstX0, dstY0, dstX1, dstY1,
                    GL11.GL_COLOR_BUFFER_BIT, filter);
            } else {
                Stereoscopic.LOG.warn("[blit] final-pass draw FBO incomplete: status=0x{}",
                    Integer.toHexString(drawStatus));
            }
            if (wasScissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
        } finally {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDraw);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
            GL30.glDeleteFramebuffers(drawFbo);
        }
    }

    @Unique
    private static boolean stereoscopic$eyeActive() {
        if (!PerEyeRenderTargetHooks.IRIS_PRESENT) return false;
        StereoState s = StereoState.INSTANCE;
        if (!s.isActive()) return false;
        return s.getCurrentEye() != StereoState.Eye.MONO;
    }
}
