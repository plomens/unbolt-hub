// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.play;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.ImageFormat;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureFailure;
import android.hardware.camera2.CaptureRequest;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.Size;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.unbolt.hub.R;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Camera PPG toy. It reads average luma from the centre of the frame while the torch is on.
 * Frames are processed in memory only and are never saved or uploaded.
 */
public class PulseView extends View implements LifecycleToy {

    public interface Listener {
        void onStatus(String status);
    }

    private static final int HISTORY = 900;
    private static final int WAVE = 240;
    private static final long SESSION_MS = 30_000L;

    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint unitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint notePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint waveTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint qualityTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint qualityPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pulsePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint panelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF panelRect = new RectF();
    private final RectF qualityRect = new RectF();

    // Per-frame constants and buffers (onDraw must not allocate).
    private final int bgColour;
    private final float density;
    private final float scaledDensity;
    private final float valueSize;
    private final float[] wavePoints = new float[WAVE * 4];

    private final CameraManager cameraManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicInteger generation = new AtomicInteger();
    private final List<Sample> samples = new ArrayList<>();
    private final float[] wave = new float[WAVE];
    private final float[] waveSnapshot = new float[WAVE];

    @Nullable
    private Listener listener;
    private HandlerThread cameraThread;
    private Handler cameraHandler;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private ImageReader imageReader;
    private String cameraId;
    private Size imageSize = new Size(320, 240);
    private int afMode = CaptureRequest.CONTROL_AF_MODE_OFF;

    private volatile int activeGeneration;
    private volatile boolean reading;
    private volatile boolean destroyed;
    private volatile int bpm;
    private volatile float quality;
    private volatile float luma;
    private volatile boolean sessionComplete;
    private volatile int finalBpm;
    private volatile float finalQuality;
    private volatile long sessionStartMs;
    private volatile boolean sessionFinishScheduled;
    private volatile int sessionBpmSum;
    private volatile int sessionBpmCount;
    private volatile float sessionQualitySum;
    private int waveIndex;
    private int waveCount;
    private int sampleCount;
    private int waveCountSnapshot;
    private long lastAnalyzeMs;
    private long lastInvalidateMs;

    // Draw-path caches: the labels only change when a digit changes.
    private int bpmKey = Integer.MIN_VALUE;
    private String bpmText = "--";
    private long remainingKey = Long.MIN_VALUE;
    private String remainingText = "";
    private int qualityKey = Integer.MIN_VALUE;
    private String qualityText = "SIGNAL 0%";

    public PulseView(Context context) {
        this(context, null);
    }

    public PulseView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        setFocusable(true);
        setContentDescription("Pulse reader. Place a fingertip over the rear camera and flash.");
        density = getResources().getDisplayMetrics().density;
        scaledDensity = getResources().getDisplayMetrics().scaledDensity;
        bgColour = ContextCompat.getColor(context, R.color.uf_bg);
        valueSize = sp(76);
        cameraManager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);

        int accent = ContextCompat.getColor(context, R.color.uf_lava);
        int text = ContextCompat.getColor(context, R.color.uf_text);
        int dim = ContextCompat.getColor(context, R.color.uf_dim);
        int border = ContextCompat.getColor(context, R.color.uf_border);
        int panel = ContextCompat.getColor(context, R.color.uf_panel);

        labelPaint.setColor(dim);
        labelPaint.setTypeface(Typeface.MONOSPACE);
        labelPaint.setTextSize(sp(11));
        labelPaint.setLetterSpacing(0.08f);
        valuePaint.setColor(text);
        valuePaint.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        valuePaint.setTextAlign(Paint.Align.CENTER);
        valuePaint.setTextSize(sp(76));
        unitPaint.setColor(accent);
        unitPaint.setTypeface(Typeface.MONOSPACE);
        unitPaint.setTextAlign(Paint.Align.CENTER);
        unitPaint.setTextSize(sp(13));
        notePaint.setColor(dim);
        notePaint.setTypeface(Typeface.MONOSPACE);
        notePaint.setTextSize(sp(11));
        wavePaint.setColor(accent);
        wavePaint.setStyle(Paint.Style.STROKE);
        wavePaint.setStrokeWidth(dp(2));
        wavePaint.setStrokeCap(Paint.Cap.ROUND);
        wavePaint.setStrokeJoin(Paint.Join.ROUND);
        waveTrackPaint.setColor(border);
        waveTrackPaint.setStyle(Paint.Style.STROKE);
        waveTrackPaint.setStrokeWidth(dp(1));
        qualityTrackPaint.setColor(panel);
        qualityTrackPaint.setStyle(Paint.Style.STROKE);
        qualityTrackPaint.setStrokeWidth(dp(7));
        qualityTrackPaint.setStrokeCap(Paint.Cap.ROUND);
        qualityPaint.setColor(accent);
        qualityPaint.setStyle(Paint.Style.STROKE);
        qualityPaint.setStrokeWidth(dp(7));
        qualityPaint.setStrokeCap(Paint.Cap.ROUND);
        pulsePaint.setColor(accent);
        pulsePaint.setStyle(Paint.Style.STROKE);
        pulsePaint.setStrokeWidth(dp(3));
        pulsePaint.setStrokeCap(Paint.Cap.ROUND);
        pulsePaint.setStrokeJoin(Paint.Join.ROUND);
        panelPaint.setColor(panel);
    }

    public void setListener(@Nullable Listener listener) {
        this.listener = listener;
    }

    public boolean isReading() {
        return reading;
    }

    public void startReading() {
        if (destroyed || reading) {
            return;
        }
        if (ContextCompat.checkSelfPermission(getContext(), Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            postStatus("Camera permission is required.");
            return;
        }
        if (cameraManager == null) {
            postStatus("Camera is not available on this phone.");
            return;
        }
        if (cameraId == null) {
            cameraId = findCamera();
        }
        if (cameraId == null) {
            postStatus("No rear camera with a flash was found.");
            return;
        }

        activeGeneration = generation.incrementAndGet();
        final int gen = activeGeneration;
        reading = true;
        sessionComplete = false;
        finalBpm = 0;
        finalQuality = 0;
        sessionStartMs = SystemClock.elapsedRealtime();
        sessionFinishScheduled = false;
        sessionBpmSum = 0;
        sessionBpmCount = 0;
        sessionQualitySum = 0;
        bpm = 0;
        quality = 0;
        luma = 0;
        synchronized (samples) {
            samples.clear();
        }
        waveIndex = 0;
        waveCount = 0;
        sampleCount = 0;
        lastAnalyzeMs = 0;
        postStatus("Starting 30-second reading…");
        invalidate();

        HandlerThread thread = new HandlerThread("unbolt-pulse");
        thread.start();
        cameraThread = thread;
        cameraHandler = new Handler(thread.getLooper());
        try {
            cameraManager.openCamera(cameraId, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(@NonNull CameraDevice camera) {
                    if (!isCurrent(gen)) {
                        try {
                            camera.close();
                        } catch (Throwable ignored) {
                        }
                        return;
                    }
                    cameraDevice = camera;
                    openSession(gen);
                }

                @Override
                public void onDisconnected(@NonNull CameraDevice camera) {
                    fail(gen, "Camera disconnected.");
                }

                @Override
                public void onError(@NonNull CameraDevice camera, int error) {
                    fail(gen, "Camera error " + error + ".");
                }
            }, cameraHandler);
        } catch (Throwable error) {
            fail(gen, "Could not open the camera.");
        }
    }

    public void stopReading() {
        if (!reading && cameraDevice == null && captureSession == null
                && imageReader == null && cameraThread == null) {
            return;
        }
        stopReadingInternal(false);
    }

    private void stopReadingInternal(boolean preserveResult) {
        int keepBpm = bpm;
        float keepQuality = quality;
        reading = false;
        activeGeneration = generation.incrementAndGet();
        try {
            if (captureSession != null) {
                captureSession.stopRepeating();
                captureSession.close();
            }
        } catch (Throwable ignored) {
        }
        captureSession = null;
        if (cameraId != null && cameraManager != null) {
            try {
                cameraManager.setTorchMode(cameraId, false);
            } catch (Throwable ignored) {
            }
        }
        try {
            if (cameraDevice != null) {
                cameraDevice.close();
            }
        } catch (Throwable ignored) {
        }
        cameraDevice = null;
        if (imageReader != null) {
            try {
                imageReader.close();
            } catch (Throwable ignored) {
            }
            imageReader = null;
        }
        if (cameraThread != null) {
            cameraThread.quitSafely();
            cameraThread = null;
            cameraHandler = null;
        }
        synchronized (samples) {
            samples.clear();
        }
        luma = 0;
        waveCount = 0;
        waveIndex = 0;
        sampleCount = 0;
        if (preserveResult) {
            bpm = finalBpm > 0 ? finalBpm : keepBpm;
            quality = finalQuality > 0 ? finalQuality : keepQuality;
            sessionComplete = true;
            if (bpm > 0) {
                ToyStats.recordPulse(getContext(), bpm);
                postStatus("Session complete · " + bpm + " beats/min");
            } else {
                postStatus("Session complete · no stable reading");
            }
        } else {
            bpm = 0;
            quality = 0;
            sessionComplete = false;
            postStatus("Reader stopped.");
        }
        invalidate();
    }

    private void finishSession() {
        if (!reading || sessionComplete) {
            return;
        }
        finalBpm = sessionBpmCount > 0
                ? Math.round((float) sessionBpmSum / sessionBpmCount) : bpm;
        finalQuality = sessionBpmCount > 0
                ? sessionQualitySum / sessionBpmCount : quality;
        sessionComplete = true;
        stopReadingInternal(true);
    }

    private boolean isCurrent(int gen) {
        return !destroyed && reading && gen == activeGeneration;
    }

    private String findCamera() {
        try {
            for (String id : cameraManager.getCameraIdList()) {
                CameraCharacteristics characteristics =
                        cameraManager.getCameraCharacteristics(id);
                Boolean flash = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = characteristics.get(CameraCharacteristics.LENS_FACING);
                if (flash == null || !flash || facing == null
                        || facing != CameraCharacteristics.LENS_FACING_BACK) {
                    continue;
                }
                imageSize = chooseSize(characteristics);
                afMode = chooseAfMode(characteristics);
                return id;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private Size chooseSize(CameraCharacteristics characteristics) {
        try {
            android.hardware.camera2.params.StreamConfigurationMap map =
                    characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) {
                return new Size(320, 240);
            }
            Size[] sizes = map.getOutputSizes(ImageFormat.YUV_420_888);
            if (sizes == null || sizes.length == 0) {
                return new Size(320, 240);
            }
            Size best = null;
            for (Size size : sizes) {
                if (size.getWidth() >= 320 && size.getHeight() >= 240) {
                    if (best == null
                            || size.getWidth() * size.getHeight()
                            < best.getWidth() * best.getHeight()) {
                        best = size;
                    }
                }
            }
            if (best != null) {
                return best;
            }
            best = sizes[0];
            for (Size size : sizes) {
                if (size.getWidth() * size.getHeight()
                        < best.getWidth() * best.getHeight()) {
                    best = size;
                }
            }
            return best;
        } catch (Throwable ignored) {
            return new Size(320, 240);
        }
    }

    private int chooseAfMode(CameraCharacteristics characteristics) {
        try {
            int[] modes = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
            if (modes == null) {
                return CaptureRequest.CONTROL_AF_MODE_OFF;
            }
            for (int mode : modes) {
                if (mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) {
                    return mode;
                }
            }
            for (int mode : modes) {
                if (mode == CaptureRequest.CONTROL_AF_MODE_AUTO) {
                    return mode;
                }
            }
        } catch (Throwable ignored) {
        }
        return CaptureRequest.CONTROL_AF_MODE_OFF;
    }

    private void openSession(int gen) {
        CameraDevice device = cameraDevice;
        Handler handler = cameraHandler;
        if (!isCurrent(gen) || device == null || handler == null) {
            return;
        }
        try {
            ImageReader reader = ImageReader.newInstance(imageSize.getWidth(),
                    imageSize.getHeight(), ImageFormat.YUV_420_888, 2);
            reader.setOnImageAvailableListener(r -> onImageAvailable(gen, r), handler);
            imageReader = reader;
            device.createCaptureSession(Collections.singletonList(reader.getSurface()),
                    new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(@NonNull CameraCaptureSession session) {
                            if (!isCurrent(gen)) {
                                try {
                                    session.close();
                                } catch (Throwable ignored) {
                                }
                                return;
                            }
                            captureSession = session;
                            try {
                                CaptureRequest.Builder builder =
                                        device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                                builder.addTarget(reader.getSurface());
                                builder.set(CaptureRequest.FLASH_MODE,
                                        CaptureRequest.FLASH_MODE_TORCH);
                                builder.set(CaptureRequest.CONTROL_AE_MODE,
                                        CaptureRequest.CONTROL_AE_MODE_ON);
                                builder.set(CaptureRequest.CONTROL_AF_MODE, afMode);
                                session.setRepeatingRequest(builder.build(),
                                        new CameraCaptureSession.CaptureCallback() {
                                            @Override
                                            public void onCaptureFailed(
                                                    @NonNull CameraCaptureSession session,
                                                    @NonNull CaptureRequest request,
                                                    @NonNull CaptureFailure failure) {
                                                fail(gen, "The camera stream stopped.");
                                            }
                                        }, handler);
                                postStatus("Hold your fingertip over the rear lens and flash.");
                            } catch (Throwable error) {
                                fail(gen, "Could not start the camera stream.");
                            }
                        }

                        @Override
                        public void onConfigureFailed(@NonNull CameraCaptureSession session) {
                            fail(gen, "The camera stream was rejected.");
                        }
                    }, handler);
        } catch (Throwable error) {
            fail(gen, "Could not prepare the camera.");
        }
    }

    private void onImageAvailable(int gen, ImageReader reader) {
        if (!isCurrent(gen) || reader != imageReader) {
            return;
        }
        Image image = null;
        try {
            image = reader.acquireLatestImage();
            if (image == null) {
                return;
            }
            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer buffer = plane.getBuffer();
            int width = image.getWidth();
            int height = image.getHeight();
            int rowStride = plane.getRowStride();
            int pixelStride = plane.getPixelStride();
            int left = width / 4;
            int right = width * 3 / 4;
            int top = height / 4;
            int bottom = height * 3 / 4;
            long sum = 0;
            int count = 0;
            for (int y = top; y < bottom; y += 2) {
                int row = y * rowStride;
                for (int x = left; x < right; x += 2) {
                    int index = row + x * pixelStride;
                    if (index >= 0 && index < buffer.limit()) {
                        sum += buffer.get(index) & 0xFF;
                        count++;
                    }
                }
            }
            if (count == 0) {
                return;
            }
            luma = sum / (float) count;
            addSample(gen, image.getTimestamp(), luma);
        } catch (Exception ignored) {
        } finally {
            if (image != null) {
                image.close();
            }
        }
    }

    private void addSample(int gen, long timestampNs, float value) {
        if (!isCurrent(gen)) {
            return;
        }
        int size;
        synchronized (samples) {
            samples.add(new Sample(timestampNs, value));
            while (samples.size() > HISTORY) {
                samples.remove(0);
            }
            size = samples.size();
            sampleCount++;
            if (sampleCount > 10) {
                wave[waveIndex] = value;
                waveIndex = (waveIndex + 1) % WAVE;
                waveCount = Math.min(WAVE, waveCount + 1);
            }
        }

        long now = SystemClock.elapsedRealtime();
        if (now - lastAnalyzeMs >= 450 && size >= 45) {
            lastAnalyzeMs = now;
            analyze(gen);
        }
        if (now - lastInvalidateMs >= 40) {
            lastInvalidateMs = now;
            postInvalidate();
        }
        if (reading && !sessionComplete && !sessionFinishScheduled
                && now - sessionStartMs >= SESSION_MS) {
            sessionFinishScheduled = true;
            mainHandler.post(() -> {
                if (isCurrent(gen)) {
                    finishSession();
                }
            });
        }
    }

    private void analyze(int gen) {
        float[] values;
        long[] timestamps;
        synchronized (samples) {
            int size = samples.size();
            if (size < 45) {
                return;
            }
            values = new float[size];
            timestamps = new long[size];
            for (int i = 0; i < size; i++) {
                Sample sample = samples.get(i);
                values[i] = sample.value;
                timestamps[i] = sample.timestampNs;
            }
        }
        int estimate = PulseMath.estimateBpm(values, timestamps);
        if (!isCurrent(gen)) {
            return;
        }
        if (estimate > 0) {
            float signal = signalQuality(values);
            bpm = estimate;
            quality = signal;
            sessionBpmSum += estimate;
            sessionBpmCount++;
            sessionQualitySum += signal;
            postStatus("Reading · " + bpm + " beats/min · keep still");
        } else {
            quality = 0;
            if (luma < 10) {
                postStatus("Cover the lens and flash with your fingertip.");
            } else {
                postStatus("Measuring · hold still and keep the finger still.");
            }
        }
    }

    private float signalQuality(float[] values) {
        int from = Math.max(0, values.length - 90);
        double mean = 0;
        int count = 0;
        for (int i = from; i < values.length; i++) {
            mean += values[i];
            count++;
        }
        if (count == 0) {
            return 0;
        }
        mean /= count;
        double variance = 0;
        for (int i = from; i < values.length; i++) {
            double delta = values[i] - mean;
            variance += delta * delta;
        }
        variance /= count;
        return (float) Math.min(1, Math.sqrt(variance) / 4.0);
    }

    private void fail(int gen, String message) {
        if (!isCurrent(gen)) {
            return;
        }
        mainHandler.post(() -> {
            if (!isCurrent(gen) || destroyed) {
                return;
            }
            stopReadingInternal(false);
            postStatus(message);
        });
    }

    private void postStatus(String message) {
        if (destroyed || listener == null) {
            return;
        }
        mainHandler.post(() -> {
            if (!destroyed && listener != null) {
                listener.onStatus(message);
            }
        });
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(bgColour);
        float width = getWidth();
        float height = getHeight();
        if (sessionComplete) {
            drawSummary(canvas, width, height);
            return;
        }
        if (!reading) {
            drawIdle(canvas, width, height);
            return;
        }
        synchronized (samples) {
            waveCountSnapshot = waveCount;
            for (int i = 0; i < waveCount; i++) {
                waveSnapshot[i] = wave[(waveIndex - waveCount + i + WAVE) % WAVE];
            }
        }
        drawReading(canvas, width, height);
    }

    private String bpmText() {
        if (bpmKey != bpm) {
            bpmKey = bpm;
            bpmText = bpm > 0 ? String.valueOf(bpm) : "--";
        }
        return bpmText;
    }

    private String remainingText(long remainingSeconds) {
        if (remainingKey != remainingSeconds) {
            remainingKey = remainingSeconds;
            remainingText = remainingSeconds + "s";
        }
        return remainingText;
    }

    private String qualityText() {
        int percent = Math.round(quality * 100);
        if (qualityKey != percent) {
            qualityKey = percent;
            qualityText = "SIGNAL " + percent + "%";
        }
        return qualityText;
    }

    private void drawIdle(Canvas canvas, float width, float height) {
        float cx = width / 2f;
        float cy = height * 0.42f;
        labelPaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText("PULSE / CAMERA", cx, cy - dp(56), labelPaint);
        drawPulseLine(canvas, cx, cy - dp(8), width * 0.34f);
        valuePaint.setTextSize(sp(22));
        canvas.drawText("Tap Start reading", cx, cy + dp(48), valuePaint);
        notePaint.setTextAlign(Paint.Align.CENTER);
        notePaint.setTextSize(sp(12));
        canvas.drawText("Fingertip on the rear lens + flash", cx, cy + dp(78), notePaint);
        canvas.drawText("Everything is processed on this phone.", cx, height - dp(28), notePaint);
    }

    private void drawReading(Canvas canvas, float width, float height) {
        float cx = width / 2f;
        labelPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText("PULSE / CAMERA", dp(22), dp(28), labelPaint);
        labelPaint.setTextAlign(Paint.Align.RIGHT);
        long remaining = Math.max(0,
                (SESSION_MS - (SystemClock.elapsedRealtime() - sessionStartMs) + 999) / 1000);
        canvas.drawText(remainingText(remaining), width - dp(22), dp(28), labelPaint);

        valuePaint.setTextSize(valueSize);
        canvas.drawText(bpmText(), cx, height * 0.34f, valuePaint);
        unitPaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText("BEATS/MIN", cx, height * 0.34f + dp(22), unitPaint);

        drawQualityBar(canvas, width, height);
        drawWave(canvas, width, height);
        notePaint.setTextAlign(Paint.Align.CENTER);
        notePaint.setTextSize(sp(11));
        canvas.drawText("Experimental · not a medical device", cx, height - dp(20), notePaint);
    }

    private void drawQualityBar(Canvas canvas, float width, float height) {
        float barLeft = width * 0.22f;
        float barRight = width * 0.78f;
        float barY = height * 0.43f;
        float cx = width / 2f;
        qualityRect.set(barLeft, barY - dp(4), barRight, barY + dp(4));
        canvas.drawRoundRect(qualityRect, dp(4), dp(4), qualityTrackPaint);
        if (quality > 0) {
            qualityRect.right = barLeft + (barRight - barLeft) * quality;
            canvas.drawRoundRect(qualityRect, dp(4), dp(4), qualityPaint);
        }
        labelPaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(qualityText(), cx, barY + dp(24), labelPaint);
    }

    private void drawSummary(Canvas canvas, float width, float height) {
        float cx = width / 2f;
        labelPaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText("PULSE / SESSION COMPLETE", cx, dp(34), labelPaint);
        valuePaint.setTextSize(valueSize);
        canvas.drawText(bpmText(), cx, height * 0.34f, valuePaint);
        unitPaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText("BEATS/MIN", cx, height * 0.34f + dp(22), unitPaint);

        drawQualityBar(canvas, width, height);
        notePaint.setTextAlign(Paint.Align.CENTER);
        notePaint.setTextSize(sp(13));
        canvas.drawText(bpm > 0 ? "30-second estimate" : "No stable reading this time",
                cx, height * 0.56f, notePaint);
        notePaint.setTextSize(sp(11));
        canvas.drawText("Tap Start reading to try again", cx, height * 0.61f, notePaint);
        canvas.drawText("Experimental · not a medical device", cx, height - dp(20), notePaint);
    }

    private void drawWave(Canvas canvas, float width, float height) {
        float left = dp(22);
        float right = width - dp(22);
        float top = height * 0.54f;
        float bottom = height * 0.78f;
        if (right <= left || bottom <= top || right - left <= dp(20)) {
            return;
        }
        panelRect.set(left, top, right, bottom);
        canvas.drawRoundRect(panelRect, dp(16), dp(16), panelPaint);
        for (int i = 1; i < 4; i++) {
            float y = top + (bottom - top) * i / 4f;
            canvas.drawLine(left + dp(10), y, right - dp(10), y, waveTrackPaint);
        }
        if (waveCountSnapshot < 2) {
            labelPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("waiting for samples", (left + right) / 2f,
                    (top + bottom) / 2f, labelPaint);
            return;
        }
        float min = Float.MAX_VALUE;
        float max = -Float.MAX_VALUE;
        for (int i = 0; i < waveCountSnapshot; i++) {
            min = Math.min(min, waveSnapshot[i]);
            max = Math.max(max, waveSnapshot[i]);
        }
        float range = Math.max(1f, max - min);
        float step = (right - left - dp(20)) / Math.max(1, WAVE - 1);
        float plotHeight = bottom - top - dp(20);
        int points = 0;
        float lastX = left + dp(10);
        float lastY = bottom - dp(10) - ((waveSnapshot[0] - min) / range) * plotHeight;
        for (int i = 1; i < waveCountSnapshot; i++) {
            float px = left + dp(10) + i * step;
            float py = bottom - dp(10) - ((waveSnapshot[i] - min) / range) * plotHeight;
            // A single drawLines call replaces one drawLine per sample.
            wavePoints[points++] = lastX;
            wavePoints[points++] = lastY;
            wavePoints[points++] = px;
            wavePoints[points++] = py;
            lastX = px;
            lastY = py;
        }
        canvas.drawLines(wavePoints, 0, points, wavePaint);
    }

    private void drawPulseLine(Canvas canvas, float cx, float cy, float halfWidth) {
        float left = cx - halfWidth;
        float step = halfWidth * 2f / 8f;
        canvas.drawLine(left, cy, left + step, cy, pulsePaint);
        canvas.drawLine(left + step, cy, left + step * 1.6f, cy - dp(20), pulsePaint);
        canvas.drawLine(left + step * 1.6f, cy - dp(20), left + step * 2.2f,
                cy + dp(24), pulsePaint);
        canvas.drawLine(left + step * 2.2f, cy + dp(24), left + step * 2.9f,
                cy, pulsePaint);
        canvas.drawLine(left + step * 2.9f, cy, left + halfWidth * 2f, cy, pulsePaint);
    }

    @Override
    public void start() {
        // The camera is only opened when the user taps Start reading.
    }

    @Override
    public void stop() {
        stopReading();
    }

    @Override
    public void destroy() {
        destroyed = true;
        listener = null;
        stopReadingInternal(false);
        mainHandler.removeCallbacksAndMessages(null);
    }

    @Override
    public void saveState(Bundle out) {
        if (sessionComplete) {
            out.putInt("bpm", bpm);
            out.putFloat("quality", quality);
            out.putBoolean("complete", true);
        }
    }

    @Override
    public void restoreState(Bundle in) {
        if (!in.getBoolean("complete", false)) {
            return;
        }
        bpm = in.getInt("bpm", 0);
        quality = in.getFloat("quality", 0f);
        sessionComplete = true;
        reading = false;
        bpmKey = Integer.MIN_VALUE;
        qualityKey = Integer.MIN_VALUE;
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopReading();
        super.onDetachedFromWindow();
    }

    private float dp(float value) {
        return value * density;
    }

    private float sp(float value) {
        return value * scaledDensity;
    }

    private static final class Sample {
        final long timestampNs;
        final float value;

        Sample(long timestampNs, float value) {
            this.timestampNs = timestampNs;
            this.value = value;
        }
    }
}
