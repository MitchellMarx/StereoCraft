package com.mitchellmarx.stereoscopic.test;

/** State the test mixins record for the checks (mixin classes can't be referenced). */
public final class StereoTestProbe {
    private StereoTestProbe() {}

    /** Cloud UBO slot the LEFT eye wrote this frame. */
    public static Object cloudLeftSlot;
    /** Stereo frames whose RIGHT eye wrote the LEFT eye's cloud UBO slot, out of all stereo frames seen. */
    public static int cloudSharedSlotFrames, cloudFrames;

    public static void cloudUboWritten(boolean leftEye, boolean rightEye, Object slot) {
        if (leftEye) cloudLeftSlot = slot;
        else if (rightEye && cloudLeftSlot != null) {
            cloudFrames++;
            if (slot == cloudLeftSlot) cloudSharedSlotFrames++;
            cloudLeftSlot = null;
        }
    }
}
