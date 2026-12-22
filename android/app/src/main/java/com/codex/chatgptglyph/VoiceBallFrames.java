package com.codex.chatgptglyph;

import java.util.Random;

/** A periodic, soft collision with the inside of the circular LED array. */
final class VoiceBallFrames {
    static final int FRAME_MS = 40;
    static final int FRAME_COUNT = 60_000 / FRAME_MS;
    private static final int ORIGINAL_HITS = 76;
    private static final double FLIGHT_SPEED = 2.25;
    static final double CONTACT = 130.0 / FRAME_MS; // Half of the 260 ms collision.
    private static final double TAU = Math.PI * 2;
    private static final Hit[] HITS = buildPath();
    private static final double OPEN_FRAME = HITS[1].frame / 2;

    static int frameAt(long elapsedMs) {
        return (int)(Math.floorMod(elapsedMs, 60_000L) / FRAME_MS);
    }

    static int untilNextFrame(long elapsedMs) {
        return FRAME_MS - Math.floorMod(elapsedMs, FRAME_MS);
    }

    private static final class Hit {
        double frame;
        double angle, slide, compression, arc;
    }

    private static Hit[] buildPath() {
        // Scale free flight only. Each impact keeps its original compression and recovery time.
        // Additional arcs fill the remainder so the animation still loops at exactly 60 s.
        double lap = acceleratedTime(FRAME_COUNT, ORIGINAL_HITS);
        int extra = (int) Math.round((FRAME_COUNT - lap) * ORIGINAL_HITS / lap);
        Hit[] path = new Hit[ORIGINAL_HITS + extra];
        Random random = new Random(0xCE115L);
        addLap(path, random, 0, ORIGINAL_HITS, 0, lap);
        addLap(path, random, ORIGINAL_HITS, extra, lap, FRAME_COUNT - lap);
        // The shared wall contact must have the same slide at both ends of the first lap.
        path[ORIGINAL_HITS].slide = path[0].slide;
        path[ORIGINAL_HITS].compression = path[0].compression;
        return path;
    }

    static double acceleratedTime(double originalFrame, int hits) {
        return acceleratedTime(originalFrame, hits, FLIGHT_SPEED);
    }

    private static double acceleratedTime(double originalFrame, int hits, double flightSpeed) {
        double contact = hits * 2 * CONTACT;
        return contact + (originalFrame - contact) / flightSpeed;
    }

    // Alternating flight and contact boundaries, starting and ending midway through flight.
    // Every tempo visits exactly the same poses, with 260 ms reserved for each impact.
    static double[] timeline(double flightSpeed) {
        double[] edges = new double[HITS.length * 2 + 2];
        for (int i = 1; i <= HITS.length; i++) {
            double peak = (i == HITS.length ? FRAME_COUNT : HITS[i].frame) - OPEN_FRAME;
            edges[2 * i - 1] = acceleratedTime(peak - CONTACT, i - 1, flightSpeed);
            edges[2 * i] = edges[2 * i - 1] + 2 * CONTACT;
        }
        edges[edges.length - 1] = acceleratedTime(FRAME_COUNT, HITS.length, flightSpeed);
        return edges;
    }

    // Correlated changes in spin vary the reflection without a sharp turn mid-flight.
    // Each lap closes at the same angle. Keep sub-frame hit times to avoid timing drift.
    private static void addLap(Hit[] path, Random random, int offset, int count,
                               double startFrame, double duration) {
        double[] spin = new double[count];
        double[] step = new double[count];
        double[] time = new double[count];
        double totalAngle = 0, totalTime = 0;
        for (int i = 0; i < count; i++) spin[i] = 2 * random.nextDouble() - 1;
        for (int i = 0; i < count; i++) {
            double prev = spin[(i + count - 1) % count], next = spin[(i + 1) % count];
            step[i] = Math.PI + .95 * spin[i] + .47 * (prev + next);
            totalAngle += step[i];
        }
        double correction = (Math.rint(totalAngle / TAU) * TAU - totalAngle) / count;
        for (int i = 0; i < count; i++) {
            step[i] += correction;
            time[i] = .25 + Math.sin(.5 * step[i]) * (.67 + .59 * random.nextDouble());
            totalTime += time[i];
        }

        double angle = -1.07, at = 0;
        for (int i = 0; i < count; i++) {
            Hit hit = path[offset + i] = new Hit();
            // Preserve the original rounded impact times as the reference for the speedup.
            // For new arcs distribute only free flight time by weight, never the contact time.
            hit.frame = offset == 0
                    ? acceleratedTime(Math.round(at * FRAME_COUNT / totalTime), i)
                    : startFrame + i * 2 * CONTACT + (duration - count * 2 * CONTACT) * at / totalTime;
            hit.angle = angle;
            double prev = step[(i + count - 1) % count];
            hit.slide = .075 * (Math.sin(prev) + Math.sin(step[i]));
            hit.compression = .19 + .10 * Math.sin(prev / 2) * Math.sin(step[i] / 2);
            hit.arc = .05 + random.nextDouble() * .16;
            angle += step[i];
            at += time[i];
        }
    }

    static int[] render(int size, int frame) {
        return render(size, (double) Math.floorMod(frame, FRAME_COUNT));
    }

    static int[] render(int size, double frame) {
        // Open in flight. Resolve each pose from time so dropped frames cannot drift.
        double t = (frame + OPEN_FRAME) % FRAME_COUNT;
        if (t < 0) t += FRAME_COUNT;
        int i = 0;
        while (i + 1 < HITS.length && HITS[i + 1].frame <= t) i++;
        Hit a = HITS[i], b = HITS[(i + 1) % HITS.length];
        double start = a.frame, end = i + 1 == HITS.length ? FRAME_COUNT : b.frame;
        double wall = size * .5, r = size == 25 ? 7.5 : 4.10;
        double travel = wall - r;
        if (t - start <= CONTACT || end - t <= CONTACT) {
            Hit hit = t - start <= CONTACT ? a : b;
            double u = (t - (hit == a ? start : end)) / CONTACT;
            double angle = hit.angle + u * hit.slide;
            double nx = Math.cos(angle), ny = Math.sin(angle);
            double squash = hit.compression * (1 - u * u);
            double normal = r * (1 - squash);
            double across = r / (1 - .90 * squash);
            // When the flattened face is wider than the wall's curvature allows,
            // bend it inward by the difference of the two local curvatures.
            double bend = .5 * Math.max(0, 1 / wall - normal / (across * across));
            return ellipse(size, nx * (wall - normal), ny * (wall - normal), nx, ny,
                    normal, across, bend);
        }

        // Ballistic arc joining the release point to first contact at the next wall.
        double flight = end - start - 2 * CONTACT;
        double age = t - start - CONTACT;
        double q = age / flight;
        double ax = Math.cos(a.angle + a.slide), ay = Math.sin(a.angle + a.slide);
        double dx = Math.cos(b.angle - b.slide) - ax;
        double dy = Math.sin(b.angle - b.slide) - ay;
        double x = travel * (ax + q * dx);
        double y = travel * (ay + q * dy - 4 * a.arc * q * (1 - q));
        double vy = dy - 4 * a.arc * (1 - 2 * q);
        double speed = Math.hypot(dx, vy);
        // Stretch along velocity on launch, settle with a small damped overshoot.
        double stretch = 1 + .22 * Math.sin(.68 * age) * Math.exp(-.25 * age)
                * Math.min(1, (flight - age) / 3);
        return ellipse(size, x, y, dx / speed, vy / speed, r * stretch, r / stretch, 0);
    }

    private static int[] ellipse(int size, double x, double y, double nx, double ny,
                                 double along, double across, double bend) {
        int[] pixels = new int[size * size];
        double cx = (size - 1) / 2.0 + x, cy = (size - 1) / 2.0 + y;
        double extent = Math.max(along, across) + bend * across * across + .6;
        for (int row = Math.max(0, (int)Math.ceil(cy - extent)); row <= Math.min(size - 1,cy + extent); row++) {
            int left = (size - GlyphGrid.width(size, row)) / 2;
            int first = Math.max(left, (int)Math.ceil(cx - extent));
            int last = Math.min(size - left - 1, (int)Math.floor(cx + extent));
            for (int col = first; col <= last; col++) {
                double px = col - cx, py = row - cy;
                double tangent = py * nx - px * ny;
                double u = (px * nx + py * ny + bend * tangent * tangent) / along;
                double v = tangent / across;
                double d = Math.sqrt(u * u + v * v);
                double coverage = Math.min(1, .5 + (1 - d) * Math.min(along, across));
                if (coverage <= 0) continue;
                // Fixed upper-left light: the highlight doesn't spin with the velocity.
                double z = Math.sqrt(Math.max(0, 1 - d * d));
                double light = .83 * z - .36 * (u * nx - v * ny) - .43 * (u * ny + v * nx);
                double level = Math.min(255, 116 + 163 * Math.max(0, light));
                pixels[row * size + col] = (int)Math.round(coverage * level);
            }
        }
        return pixels;
    }
}
