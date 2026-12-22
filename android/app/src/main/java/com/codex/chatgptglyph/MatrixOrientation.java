package com.codex.chatgptglyph;

/** Gravity in the front-screen coordinate system; output rotates the rear matrix clockwise. */
final class MatrixOrientation {
    private int quarter;
    private int pending = -1;
    private long pendingSince;
    private long lastAt = -1;
    private float x, y, z;

    MatrixOrientation(int initialQuarter) { quarter = Math.floorMod(initialQuarter, 4); }
    int quarter() { return quarter; }
    void resetSamples() { pending = -1; lastAt = -1; }

    boolean sample(float gx, float gy, float gz, long atMillis) {
        if (!Float.isFinite(gx) || !Float.isFinite(gy) || !Float.isFinite(gz)
                || atMillis < 0 || (lastAt >= 0 && atMillis <= lastAt)) return false;
        double magnitude = Math.sqrt(gx * gx + gy * gy + gz * gz);
        if (magnitude < 7 || magnitude > 12.5) { resetSamples(); return false; }
        if (lastAt < 0 || atMillis - lastAt > 1500) {
            x = gx; y = gy; z = gz;
            pending = -1;
        } else {
            x += .4f * (gx - x); y += .4f * (gy - y); z += .4f * (gz - z);
        }
        lastAt = atMillis;
        double planar = Math.hypot(x, y);
        if (planar < 4 || planar / Math.sqrt(x * x + y * y + z * z) < .45) {
            pending = -1;
            return false; // Flat face-up/down has no reliable in-plane reading direction.
        }
        // Match the SDK's matrix axes: the prior extra rear-view X inversion
        // reversed landscape orientation on the user's physical device.
        double degrees = (Math.toDegrees(Math.atan2(-x, y)) + 360) % 360;
        int candidate = ((int) Math.round(degrees / 90)) % 4;
        double distance = Math.abs(degrees - candidate * 90);
        distance = Math.min(distance, 360 - distance);
        if (candidate == quarter || distance > 32) { pending = -1; return false; }
        if (pending != candidate) {
            pending = candidate;
            pendingSince = atMillis;
            return false;
        }
        if (atMillis - pendingSince < 400) return false;
        quarter = candidate;
        pending = -1;
        return true;
    }

    static int[] rotate(int[] source, int size, int quarter) {
        if (source.length != size * size) throw new IllegalArgumentException("Invalid matrix");
        int turns = Math.floorMod(quarter, 4);
        int[] output = new int[source.length];
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
            int dx = x, dy = y;
            for (int i = 0; i < turns; i++) {
                int oldX = dx;
                dx = size - 1 - dy;
                dy = oldX;
            }
            output[dy * size + dx] = source[y * size + x];
        }
        return output;
    }

    static int migrateLegacyQuarter(int quarter, int mappingVersion) {
        return Math.floorMod(mappingVersion < 2 ? -Math.floorMod(quarter, 4) : quarter, 4);
    }
}
