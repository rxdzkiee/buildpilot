package dev.buildpilot;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

/** Smooth, acceleration-limited camera motion shared by building and combat. */
final class AimController {
    private static final float DEFAULT_YAW_STEP = 8.0f;
    private static final float DEFAULT_PITCH_STEP = 6.0f;
    private static final float RESPONSE = 0.34f;
    private static final float MIN_STEP = 0.45f;

    private AimController() {}

    static boolean lookAt(LocalPlayer player, Vec3 point) {
        return lookAt(player, point, DEFAULT_YAW_STEP, DEFAULT_PITCH_STEP);
    }

    static boolean lookAt(LocalPlayer player, Vec3 point, float maxYawStep, float maxPitchStep) {
        Vec3 delta = point.subtract(player.getEyePosition());
        double horizontal = Math.hypot(delta.x, delta.z);
        float wantedYaw = (float) (Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90.0);
        float wantedPitch = (float) -Math.toDegrees(Math.atan2(delta.y, horizontal));
        wantedPitch = clamp(wantedPitch, -90.0f, 90.0f);

        float yawDelta = wrapDegrees(wantedYaw - player.getYRot());
        float pitchDelta = wantedPitch - player.getXRot();
        float yawStep = easedStep(yawDelta, maxYawStep);
        float pitchStep = easedStep(pitchDelta, maxPitchStep);
        float nextYaw = player.getYRot() + yawStep;
        float nextPitch = clamp(player.getXRot() + pitchStep, -90.0f, 90.0f);
        player.setYRot(nextYaw);
        player.setXRot(nextPitch);
        player.setYHeadRot(nextYaw);
        return Math.abs(yawDelta) <= 1.2f && Math.abs(pitchDelta) <= 1.2f;
    }

    static boolean lookYaw(LocalPlayer player, float wantedYaw, float maxYawStep) {
        float delta = wrapDegrees(wantedYaw - player.getYRot());
        float next = player.getYRot() + easedStep(delta, maxYawStep);
        player.setYRot(next);
        player.setYHeadRot(next);
        return Math.abs(delta) <= 1.2f;
    }

    private static float easedStep(float delta, float maxStep) {
        if (Math.abs(delta) < 0.05f) return delta;
        float step = clamp(delta * RESPONSE, -Math.abs(maxStep), Math.abs(maxStep));
        if (Math.abs(step) < MIN_STEP && Math.abs(delta) > MIN_STEP) {
            step = Math.copySign(Math.min(MIN_STEP, Math.abs(delta)), delta);
        }
        return step;
    }

    private static float wrapDegrees(float value) {
        value %= 360.0f;
        if (value >= 180.0f) value -= 360.0f;
        if (value < -180.0f) value += 360.0f;
        return value;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
