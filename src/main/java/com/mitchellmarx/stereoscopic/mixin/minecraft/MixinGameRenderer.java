package com.mitchellmarx.stereoscopic.mixin.minecraft;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mitchellmarx.stereoscopic.Stereoscopic;
import com.mitchellmarx.stereoscopic.compat.iris.PerEyeRenderTargetHooks;
import com.mitchellmarx.stereoscopic.core.StereoMath;
import com.mitchellmarx.stereoscopic.core.StereoState;
import com.mitchellmarx.stereoscopic.cursor.StereoCursor;
import com.mitchellmarx.stereoscopic.render.PerEyeRenderer;
import com.mojang.renderpearl.backend.opengl.GlTexture;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.Window;
import com.mojang.renderpearl.api.textures.GpuTexture;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3fc;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(GameRenderer.class)
public abstract class MixinGameRenderer {

    @Shadow @Final private Minecraft minecraft;

    // 26.2 renames: getGameRenderState() -> gameRenderState(),
    // getMainCamera() -> mainCamera().
    @Shadow public abstract net.minecraft.client.renderer.state.GameRenderState gameRenderState();

    @Shadow public abstract Camera mainCamera();

    /**
     * Per-eye world-FB substitution. MC 26.2 moved the main render target from
     * {@code Minecraft.getMainRenderTarget()} to {@code GameRenderer.mainRenderTarget()}
     * (private field, so every external caller — including lambda-synthetics
     * inside the framegraph passes — goes through this accessor). Intercepting
     * the accessor HEAD keeps the old "every caller sees the scratch FB while
     * the eye pass runs" semantics from the 26.1.2 MixinMinecraftClient inject.
     */
    @Inject(method = "mainRenderTarget()Lcom/mojang/blaze3d/pipeline/RenderTarget;", at = @At("HEAD"), cancellable = true)
    private void stereoscopic$redirectToScratch(CallbackInfoReturnable<RenderTarget> cir) {
        if (!PerEyeRenderer.isScratchFbActive()) return;
        RenderTarget scratch = PerEyeRenderer.getScratchFb();
        if (scratch == null) return;
        cir.setReturnValue(scratch);
    }

    /**
     * First-person hand / 3D HUD (issue #11). {@code renderLevel} draws the
     * hand in {@code render3dHud} -> {@code renderItemInHand}, and those read
     * the private {@code mainRenderTarget} FIELD rather than the accessor, so
     * the scratch substitution above never applied: the hand landed on the
     * real main target at full-window size and the next eye's scratch blit
     * painted over it. Route the field reads through the accessor, as
     * MixinSkyRenderer does for SkyRenderer's captured target.
     */
    @Redirect(
        method = {"render3dHud", "renderItemInHand", "integrate3DHudDepth"},
        at = @At(value = "FIELD",
                 target = "Lnet/minecraft/client/renderer/GameRenderer;mainRenderTarget:Lcom/mojang/blaze3d/pipeline/RenderTarget;",
                 opcode = Opcodes.GETFIELD)
    )
    private RenderTarget stereoscopic$hudReadsLiveTarget(GameRenderer self) {
        return self.mainRenderTarget();
    }

    /** True once we've forced Iris's pipeline to rebuild after first stereo activation. */
    private static boolean stereoscopic$irisRebuiltForStereo = false;

    // 26.3: render()/renderLevel() lost their DeltaTracker args (extraction
    // already happened in extract(DeltaTracker, boolean)).
    @Inject(method = "render()V", at = @At("HEAD"))
    private void stereoscopic$beginFrame(CallbackInfo ci) {
        Window w = minecraft.getWindow();
        StereoState.INSTANCE.beginFrame(w.getWidth(), w.getHeight());
        StereoCursor.tick();
        stereoscopic$ensureIrisRebuiltForStereo();
        stereoscopic$refreshTerrainAfterModeChange();
    }

    /**
     * After a stereo mode change (pipeline rebuild + chunk reload), Sodium's
     * section visibility could stay empty for as long as the camera did not
     * move — terrain and entities undrawn, DH LODs and particles still there;
     * any camera turn restored it. Measured with DH loaded (heavier chunk
     * rebuilds): up to 3 of 7 mode changes per run, none for 16 mono pipeline
     * reloads. Re-run the visibility search for a while after each change,
     * as a camera movement would.
     */
    @Unique
    private void stereoscopic$refreshTerrainAfterModeChange() {
        if (!StereoState.INSTANCE.consumeTerrainRefreshFrame()) return;
        SodiumWorldRenderer sodium = SodiumWorldRenderer.instanceNullable();
        if (sodium != null) sodium.scheduleTerrainUpdate();
    }

    /**
     * When stereo is enabled in stereoscopic-options.json AND a shaderpack is loaded
     * at game launch, Iris's pipeline init runs before our scratch-FB + per-eye
     * RenderTargets ever fire. The cached pipeline state breaks per-eye world
     * rendering, and the user has to toggle shaders off+on to force a rebuild.
     * Replicate the toggle trigger once on the first stereo-active frame so
     * startup-with-stereo-already-on works without manual intervention.
     */
    private void stereoscopic$ensureIrisRebuiltForStereo() {
        if (stereoscopic$irisRebuiltForStereo) return;
        if (!StereoState.INSTANCE.isActive()) return;
        if (minecraft.level == null) return;
        PerEyeRenderTargetHooks.rebuildPipelineForStereoToggle();
        stereoscopic$irisRebuiltForStereo = true;
    }

    @Inject(method = "render()V", at = @At("RETURN"))
    private void stereoscopic$endFrame(CallbackInfo ci) {
        StereoState.INSTANCE.endFrame();
    }

    /**
     * Per-eye renderLevel wrap, redesigned for MC 26.x's render-state extraction
     * model. World rendering reads the immutable {@code CameraRenderState}
     * (snapshotted once per frame by {@code extract()}), NOT the live Camera /
     * GameRenderer, so the old "shift Camera.pos via CameraAccessor + shear
     * getBasicProjectionMatrix" approach no longer reaches the world render
     * (and getBasicProjectionMatrix no longer exists). Instead, between eyes we
     * mutate {@code cameraRenderState.pos} (eye offset) and
     * {@code cameraRenderState.projectionMatrix} (convergence shear) — both the
     * GPU projection UBO upload and the Matrix4fc handed to LevelRenderer read
     * from that state. Renders into a full-FB scratch FB (substituted via the
     * {@code mainRenderTarget()} HEAD inject above), then blits scratch -> MC
     * main FB at the eye rect with {@code GL_LINEAR}.
     */
    @WrapOperation(
        method = "render()V",
        at = @At(value = "INVOKE",
                 target = "Lnet/minecraft/client/renderer/GameRenderer;renderLevel()V")
    )
    private void stereoscopic$twoPassRenderLevel(
            GameRenderer self,
            Operation<Void> original) {
        if (!StereoState.INSTANCE.isActive()) {
            original.call(self);
            return;
        }
        CameraRenderState crs = gameRenderState().levelRenderState.cameraRenderState;
        Camera camera = mainCamera();
        Vec3 basePos = crs.pos;
        Matrix4f baseProj = new Matrix4f(crs.projectionMatrix);
        // Mono pos cached so shared passes (Iris shadow render, Sodium chunk
        // setup) can restore it for their duration — they must use the
        // un-IPD-shifted center, not either eye's offset position.
        StereoState.INSTANCE.setFrameMonoCameraPos(basePos);
        try {
            // Null-FB guard hoisted OUTSIDE the per-eye lambda: if checked
            // inside, a transient null would double-invoke original.call.
            // Scratch is not active at this point, so the accessor (with our
            // HEAD inject above) still returns the real main FB.
            RenderTarget outerCheckFb = ((GameRenderer) (Object) this).mainRenderTarget();
            if (outerCheckFb == null || outerCheckFb.getColorTexture() == null) {
                original.call(self);
                return;
            }
            PerEyeRenderer.runForEachEye(PerEyeRenderer.Pass.WORLD, () -> {
                RenderTarget realMainFb = ((GameRenderer) (Object) this).mainRenderTarget();
                int w = realMainFb.width;
                int h = realMainFb.height;
                TextureTarget scratch = PerEyeRenderer.ensureScratchFb(w, h);

                // Eye offset along the camera's local RIGHT vector. 26.x Camera
                // exposes leftVector() (= -right); negate to get right. Sign:
                // getEyeOffset() returns -ipd/2 for LEFT, +ipd/2 for RIGHT, so
                // LEFT shifts along -right to sit at the physical left eye.
                float dx = StereoState.INSTANCE.getEyeOffset();
                Vector3fc left = camera.leftVector();
                crs.pos = basePos.add(-left.x() * dx, -left.y() * dx, -left.z() * dx);
                StereoState.INSTANCE.setEyeCameraOffset(crs.pos.subtract(basePos));
                // Off-axis convergence shear on a fresh copy of the mono
                // projection (applyConvergenceShear mutates in place).
                // SBS_FULL first halves the aspect to (W/2)/H — order matters,
                // the shear reads m00 (see StereoMath.applyFullSbsAspect).
                Matrix4f eyeProj = new Matrix4f(baseProj);
                if (StereoState.INSTANCE.getFrameMode().isFull()) {
                    StereoMath.applyFullSbsAspect(eyeProj);
                }
                crs.projectionMatrix = StereoMath.applyConvergenceShear(
                    eyeProj, dx, StereoState.INSTANCE.getFrameConvergence());

                PerEyeRenderer.setScratchFbActive(true);
                try {
                    original.call(self);
                } finally {
                    PerEyeRenderer.setScratchFbActive(false);
                }
                // Clouds (issue #8): CloudRenderer.prepare writes the
                // camera-relative cloud offset into a persistently mapped
                // ring-buffer slot that rotates once per frame (endFrame).
                // The RIGHT eye's write then landed in the slot the LEFT
                // eye's queued draw had not read yet, so the LEFT eye drew
                // clouds with the RIGHT eye's offset whenever the GPU lagged
                // (left-eye-only jitter). Rotate between the eyes.
                if (StereoState.INSTANCE.getCurrentEye() == StereoState.Eye.LEFT) {
                    minecraft.levelRenderer.cloudRenderer().endFrame();
                }
                stereoscopic$blitScratchToMain(scratch, realMainFb, w, h);
            });
        } finally {
            crs.pos = basePos;
            crs.projectionMatrix = baseProj;
            StereoState.INSTANCE.setFrameMonoCameraPos(null);
            StereoState.INSTANCE.setEyeCameraOffset(Vec3.ZERO);
        }
    }

    /**
     * Raw {@code glBlitFramebuffer} (not {@code CommandEncoder.copyTextureToTexture})
     * — that forces {@code GL_NEAREST} and same-size copy, neither acceptable here.
     */
    private static void stereoscopic$blitScratchToMain(TextureTarget scratch,
                                                        RenderTarget mainFb,
                                                        int scratchW, int scratchH) {
        if (scratch == null || scratch.getColorTexture() == null) return;
        if (mainFb == null || mainFb.getColorTexture() == null) return;
        int scratchTex = stereoscopic$extractGlId(scratch.getColorTexture());
        int mainTex = stereoscopic$extractGlId(mainFb.getColorTexture());
        if (scratchTex == 0 || mainTex == 0) return;
        StereoState s = StereoState.INSTANCE;

        int prevDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int prevRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        boolean wasScissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        if (wasScissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);

        int readFbo = GL30.glGenFramebuffers();
        int drawFbo = GL30.glGenFramebuffers();
        try {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFbo);
            GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL11.GL_TEXTURE_2D, scratchTex, 0);
            GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);

            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFbo);
            GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL11.GL_TEXTURE_2D, mainTex, 0);
            GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);

            int rs = GL30.glCheckFramebufferStatus(GL30.GL_READ_FRAMEBUFFER);
            int ds = GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER);
            if (rs != GL30.GL_FRAMEBUFFER_COMPLETE || ds != GL30.GL_FRAMEBUFFER_COMPLETE) {
                Stereoscopic.LOG.warn("[scratch-blit] FBO incomplete read=0x{} draw=0x{}",
                    Integer.toHexString(rs), Integer.toHexString(ds));
                return;
            }
            int dstX0 = s.getEyeVpX();
            int dstY0 = s.getEyeVpY();
            int dstX1 = dstX0 + s.getEyeVpW();
            int dstY1 = dstY0 + s.getEyeVpH();
            GL30.glBlitFramebuffer(
                0, 0, scratchW, scratchH,
                dstX0, dstY0, dstX1, dstY1,
                GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);
        } finally {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDraw);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
            GL30.glDeleteFramebuffers(readFbo);
            GL30.glDeleteFramebuffers(drawFbo);
            if (wasScissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
        }
    }

    /**
     * Direct cast + call - NOT reflection by name. See
     * feedback_no_reflection_by_yarn_name.
     */
    private static int stereoscopic$extractGlId(GpuTexture tex) {
        if (tex instanceof GlTexture gl) return gl.glId();
        Stereoscopic.LOG.warn("[scratch-blit] glId extraction failed for non-GlTexture {}; eye blit will skip",
            tex.getClass().getName());
        return 0;
    }
}
