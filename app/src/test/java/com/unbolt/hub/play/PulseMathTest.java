// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.play;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PulseMathTest {

    private static void fill(float[] values, long[] timestamps, double bpm, double noise) {
        double frequency = bpm / 60.0;
        for (int i = 0; i < values.length; i++) {
            double seconds = i / 30.0;
            double signal = Math.sin(2 * Math.PI * frequency * seconds);
            double wobble = noise * Math.sin(2 * Math.PI * 0.17 * seconds);
            values[i] = (float) (100 + 2.5 * signal + wobble);
            timestamps[i] = (long) (seconds * 1_000_000_000L);
        }
    }

    @Test
    public void estimatesAStablePulse() {
        float[] values = new float[300];
        long[] timestamps = new long[300];
        fill(values, timestamps, 72, 0.05);
        int bpm = PulseMath.estimateBpm(values, timestamps);
        assertTrue("expected a plausible estimate, got " + bpm, bpm > 0);
        assertTrue("expected near 72, got " + bpm, Math.abs(bpm - 72) <= 4);
    }

    @Test
    public void handlesSlowerAndFasterPulses() {
        float[] values = new float[300];
        long[] timestamps = new long[300];

        fill(values, timestamps, 50, 0.04);
        int slow = PulseMath.estimateBpm(values, timestamps);
        assertTrue("expected near 50, got " + slow, Math.abs(slow - 50) <= 4);

        fill(values, timestamps, 90, 0.04);
        int fast = PulseMath.estimateBpm(values, timestamps);
        assertTrue("expected near 90, got " + fast, Math.abs(fast - 90) <= 5);
    }

    @Test
    public void refusesFlatSignals() {
        float[] values = new float[120];
        long[] timestamps = new long[120];
        for (int i = 0; i < values.length; i++) {
            values[i] = 100;
            timestamps[i] = i * 33_000_000L;
        }
        assertEquals(-1, PulseMath.estimateBpm(values, timestamps));
    }

    @Test
    public void refusesShortBuffers() {
        assertEquals(-1, PulseMath.estimateBpm(new float[10], new long[10]));
    }
}
