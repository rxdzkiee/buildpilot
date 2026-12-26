package dev.buildpilot;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Applies deterministic camera easing toward the current work target. */
final class Head {
    private static boolean active;
    private static float goalYaw, goalPitch;
    private static float yawSpeed, pitchSpeed;
    private static final float SMOOTH_TIME = 0.12f;
    private static long last;

    static void look(float yaw, float pitch) {
        goalYaw = yaw;
        goalPitch = Mth.clamp(pitch, -90f, 90f);
        active = true;
    }

    static void lookAt(LocalPlayer player, Vec3 point) {
        Vec3 d = point.subtract(player.getEyePosition());
        double flat = Math.hypot(d.x, d.z);
        // Straight up or down has no meaningful yaw, so keep the current one.
        float yaw = flat < 0.05 ? player.getYRot() : (float) Math.toDegrees(Math.atan2(d.z, d.x)) - 90f;
        look(yaw, (float) -Math.toDegrees(Math.atan2(d.y, flat)));
    }

    static float yawError(LocalPlayer player) {
        return Math.abs(Mth.wrapDegrees(goalYaw - player.getYRot()));
    }

    static float pitchError(LocalPlayer player) {
        return Math.abs(goalPitch - player.getXRot());
    }

    static void rest() {
        active = false;
        yawSpeed = pitchSpeed = 0;
        last = 0;
    }

    static void frame(LocalPlayer player, float maxSpeed) {
        if (!active) return;
        long now = System.nanoTime();
        float dt = last == 0 ? 0.016f : Math.min((now - last) / 1.0e9f, 0.05f);
        last = now;

        float omega = 2f / SMOOTH_TIME;
        float x = omega * dt;
        float decay = 1f / (1f + x + 0.48f * x * x + 0.235f * x * x * x);
        float limit = maxSpeed * SMOOTH_TIME;

        float change = Mth.clamp(-Mth.wrapDegrees(goalYaw - player.getYRot()), -limit, limit);
        float temp = (yawSpeed + omega * change) * dt;
        yawSpeed = (yawSpeed - omega * temp) * decay;
        float yawStep = -change + (change + temp) * decay;

        change = Mth.clamp(player.getXRot() - goalPitch, -limit, limit);
        temp = (pitchSpeed + omega * change) * dt;
        pitchSpeed = (pitchSpeed - omega * temp) * decay;
        float pitchStep = -change + (change + temp) * decay;

        // turn() is what the mouse uses (0.15 degrees per unit), so the camera stays smooth.
        player.turn(yawStep / 0.15, pitchStep / 0.15);
    }
}
