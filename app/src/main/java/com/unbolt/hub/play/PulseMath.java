// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.play;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Tiny, explainable PPG estimator: detrend, find peaks, take the median interval. */
public final class PulseMath {

    private PulseMath() {
    }

    /**
     * @param values        average luma samples from the camera
     * @param timestampsNs  matching timestamps in nanoseconds
     * @return beats per minute, or -1 when the signal is not usable yet
     */
    public static int estimateBpm(float[] values, long[] timestampsNs) {
        if (values == null || timestampsNs == null || values.length < 30
                || values.length != timestampsNs.length) {
            return -1;
        }
        int count = values.length;
        float[] smooth = new float[count];
        for (int i = 0; i < count; i++) {
            float left = values[Math.max(0, i - 1)];
            float right = values[Math.min(count - 1, i + 1)];
            smooth[i] = (left + values[i] + right) / 3f;
        }

        double mean = 0;
        for (float value : smooth) {
            mean += value;
        }
        mean /= count;
        double variance = 0;
        for (float value : smooth) {
            double delta = value - mean;
            variance += delta * delta;
        }
        variance /= count;
        double deviation = Math.sqrt(variance);
        if (deviation < 0.12) {
            return -1;
        }

        double threshold = mean + deviation * 0.30;
        List<Float> intervals = new ArrayList<>();
        long lastPeak = Long.MIN_VALUE;
        for (int i = 1; i < count - 1; i++) {
            if (smooth[i] <= threshold
                    || smooth[i] < smooth[i - 1]
                    || smooth[i] <= smooth[i + 1]) {
                continue;
            }
            long timestamp = timestampsNs[i];
            if (lastPeak != Long.MIN_VALUE) {
                double seconds = (timestamp - lastPeak) / 1_000_000_000d;
                if (seconds >= 0.30 && seconds <= 1.60) {
                    intervals.add((float) seconds);
                }
            }
            lastPeak = timestamp;
        }
        if (intervals.size() < 3) {
            return -1;
        }

        int from = Math.max(0, intervals.size() - 8);
        List<Float> recent = new ArrayList<>(intervals.subList(from, intervals.size()));
        Collections.sort(recent);
        float median = recent.get(recent.size() / 2);
        if (median <= 0) {
            return -1;
        }
        int bpm = Math.round(60f / median);
        return bpm >= 40 && bpm <= 200 ? bpm : -1;
    }
}
