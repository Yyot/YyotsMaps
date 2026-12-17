package com.voxelradar.gui;

/**
 * Independent navigation camera for the full-screen map.
 *
 * This camera only changes the map viewport. It never writes to the player,
 * the active ClientLevel, or Minecraft's first-person camera.
 */
public final class MapCamera {
    private static final double MAX_HORIZONTAL_SPEED = 48.0;
    private static final double MAX_VERTICAL_SPEED = 32.0;
    private static final double ACCELERATION = 10.0;

    private double x;
    private double y = 64.0;
    private double z;
    private double velocityX;
    private double velocityY;
    private double velocityZ;
    private float yaw = 45.0f;
    private float pitch = 35.0f;

    public void setPosition(double x, double y, double z) {
        this.x = x;
        this.y = y;
        this.z = z;
        velocityX = velocityY = velocityZ = 0.0;
    }

    public void setRotation(float yaw, float pitch) {
        this.yaw = wrapDegrees(yaw);
        this.pitch = clamp(pitch, -85.0f, 85.0f);
    }

    public void rotate(double deltaYaw, double deltaPitch) {
        yaw = wrapDegrees((float) (yaw + deltaYaw));
        pitch = clamp((float) (pitch + deltaPitch), -85.0f, 85.0f);
    }

    public void update(boolean forward, boolean backward, boolean left, boolean right,
                       boolean up, boolean down, double deltaSeconds) {
        double dt = Math.max(0.0, Math.min(deltaSeconds, 0.05));
        if (dt == 0.0) return;

        double yawRad = Math.toRadians(yaw);
        double pitchRad = Math.toRadians(pitch);
        double horizontalLook = Math.cos(pitchRad);

        // Minecraft-style yaw: 0 faces +Z, positive yaw turns toward -X.
        double forwardX = -Math.sin(yawRad) * horizontalLook;
        double forwardY = -Math.sin(pitchRad);
        double forwardZ = Math.cos(yawRad) * horizontalLook;
        double rightX = Math.cos(yawRad);
        double rightZ = Math.sin(yawRad);

        double inputX = (forward ? forwardX : 0.0) + (backward ? -forwardX : 0.0)
                + (right ? rightX : 0.0) + (left ? -rightX : 0.0);
        double inputY = (forward ? forwardY : 0.0) + (backward ? -forwardY : 0.0)
                + (up ? 1.0 : 0.0) + (down ? -1.0 : 0.0);
        double inputZ = (forward ? forwardZ : 0.0) + (backward ? -forwardZ : 0.0);

        double inputLength = Math.sqrt(inputX * inputX + inputY * inputY + inputZ * inputZ);
        if (inputLength > 1.0) {
            inputX /= inputLength;
            inputY /= inputLength;
            inputZ /= inputLength;
        }

        double targetX = inputX * MAX_HORIZONTAL_SPEED;
        double targetY = inputY * MAX_VERTICAL_SPEED;
        double targetZ = inputZ * MAX_HORIZONTAL_SPEED;
        double blend = 1.0 - Math.exp(-ACCELERATION * dt);

        velocityX += (targetX - velocityX) * blend;
        velocityY += (targetY - velocityY) * blend;
        velocityZ += (targetZ - velocityZ) * blend;

        x += velocityX * dt;
        y += velocityY * dt;
        z += velocityZ * dt;
    }

    public double x() { return x; }
    public double y() { return y; }
    public double z() { return z; }
    public float yaw() { return yaw; }
    public float pitch() { return pitch; }

    /** Vertical projection factor: looking down reveals more of the map surface. */
    public float pitchProjection() {
        return Math.max(0.12f, (float) Math.sin(Math.toRadians(pitch)));
    }

    public double speed() {
        return Math.sqrt(velocityX * velocityX + velocityY * velocityY + velocityZ * velocityZ);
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
