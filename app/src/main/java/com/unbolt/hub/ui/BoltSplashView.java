// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.Choreographer;
import android.view.View;

/**
 * Unbolt launch animation - the family startup lockup.
 *
 * A native rendering of the shared splash design (bolt-splash.css): the bolt in
 * a thin accent ring, the UNBOLT wordmark, the product name, the accent rule,
 * the suite caption and the progress bar, centred as one column. Every length
 * is a dp of the web design's px, so the lockup keeps its proportions at any
 * density. The timeline is the design's, exactly, 1400 ms:
 *
 *   0     bloom and bolt (220 ms pop with overshoot)
 *   180   ring traces on (160 ms) and fades in (110 ms); it stays
 *   440   UNBOLT letters, 18 ms apart, 160 ms each
 *   640   product name (260 ms)
 *   720   accent rule, drawn out from the centre (220 ms)
 *   780   caption (180 ms)
 *   860   progress track (160 ms)
 *   900   progress fill (320 ms, done at 1220)
 *   1220  fade out (180 ms, gone at 1400)
 *
 * Tap to skip. The timeline starts on the first drawn frame, so it is never
 * spent while the process is still starting. Reduced motion shows the finished
 * lockup and hard-cuts after 200 ms. No per-frame allocation: geometry, shaders
 * and glyph widths are built in onSizeChanged; onDraw only mutates them.
 */
public final class BoltSplashView extends View {

    private static final String TAG = "BoltSplash";

    // The design's timeline, in ms (bolt-splash.css).
    private static final long TOTAL_MS = 1400L;
    private static final float POP_MS = 220f;
    private static final float BLOOM_MS = 420f;
    private static final float RIM_AT = 180f;
    private static final float RIM_DUR = 160f;
    private static final float RIM_IN_MS = 110f;
    private static final float TAG_AT = 640f;
    private static final float TAG_DUR = 260f;
    private static final float TEXT_AT = 440f;
    private static final float STAGGER = 18f;
    private static final float LETTER_POP_MS = 160f;
    private static final float LETTER_FADE_MS = 120f;
    private static final float RULE_AT = 720f;
    private static final float RULE_MS = 220f;
    private static final float CAPTION_AT = 780f;
    private static final float CAPTION_MS = 180f;
    private static final float TRACK_AT = 860f;
    private static final float TRACK_MS = 160f;
    private static final float FILL_AT = 900f;
    private static final float FILL_MS = 320f;
    private static final float FADE_AT = 1220f;
    private static final float FADE_MS = 180f;

    private static final float REDUCED_HOLD_MS = 200f;

    private static final String CAPTION = "Unbolt One Suite";
    private static final String WORDMARK = "UNBOLT";

    private static final int BG = 0xFF010208;
    private static final int STAGE_CENTER = 0xFF0A101E;
    private static final int ACCENT = 0xFF6F8CFF;
    private static final int TEXT_COLOR = 0xFFF2F5FF;
    private static final int DIM = 0xFF9AA6C3;
    private static final int TRACK_COLOR = 0xFFFFFFFF;

    private static final float[] BOLT_X = {76f, 32f, 58f, 52f, 96f, 70f};
    private static final float[] BOLT_Y = {6f, 66f, 66f, 122f, 62f, 62f};

    private static float expo(float t) {
        return t >= 1f ? 1f : 1f - (float) Math.pow(2.0, -10.0 * t);
    }

    private static float out(float t) {
        return 1f - (1f - t) * (1f - t);
    }

    /** Back-out approximation of cubic-bezier(.3, 1.72, .5, 1) - reaches ~1.09. */
    private static float outBack(float t, float overshoot) {
        float u = t - 1f;
        return 1f + (overshoot + 1f) * u * u * u + overshoot * u * u;
    }

    private static int withAlpha(int color, float alpha) {
        return Color.argb((int) (alpha * 255f), Color.red(color), Color.green(color), Color.blue(color));
    }

    private final Path boltPath = new Path();
    private final RectF ringRect = new RectF();

    private final Paint stagePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bloomPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boltPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tagPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint captionPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rulePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final char[] wordChars = WORDMARK.toCharArray();
    private final float[] wordWidths = new float[wordChars.length];
    private final float[] wordX = new float[wordChars.length];
    private float wordWidth = 0f;

    private final String productName;

    private Shader stageShader;
    private Shader bloomShader;

    private float density = 1f;
    private float cx = 0f;
    private float ringCy = 0f;
    private float ringR = 0f;
    private float boltS = 1f;

    private float wordBase = 0f;
    private float nameBase = 0f;
    private float ruleY = 0f;
    private float ruleW = 0f;
    private float ruleH = 0f;
    private float captionBase = 0f;
    private float progY = 0f;
    private float progW = 0f;
    private float progH = 0f;

    private int metricsW = 0;
    private int metricsH = 0;

    private final long startUptime = SystemClock.uptimeMillis();
    private long start = 0L;
    private Runnable onDone;
    private boolean done = false;
    private boolean armed = false;
    private boolean reduced = false;
    private boolean forceReduced = false;
    private long frozenAt = -1L;

    private final Choreographer.FrameCallback frameCallback = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            if (done) return;
            long t = SystemClock.uptimeMillis() - start;
            setAlpha(t <= FADE_AT ? 1f : Math.max(0f, Math.min(1f, 1f - (t - FADE_AT) / FADE_MS)));
            invalidate();
            if (t >= TOTAL_MS) finish();
            else Choreographer.getInstance().postFrameCallback(this);
        }
    };

    public BoltSplashView(Context context) {
        super(context);
        boltPath.moveTo(BOLT_X[0], BOLT_Y[0]);
        for (int i = 1; i < BOLT_X.length; i++) boltPath.lineTo(BOLT_X[i], BOLT_Y[i]);
        boltPath.close();

        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeCap(Paint.Cap.ROUND);
        ringPaint.setColor(ACCENT);

        boltPaint.setStyle(Paint.Style.FILL);
        boltPaint.setColor(ACCENT);

        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeJoin(Paint.Join.ROUND);
        glowPaint.setStrokeCap(Paint.Cap.ROUND);
        glowPaint.setColor(ACCENT);

        textPaint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        tagPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tagPaint.setTextAlign(Paint.Align.CENTER);
        captionPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        captionPaint.setTextAlign(Paint.Align.CENTER);
        rulePaint.setColor(ACCENT);
        trackPaint.setColor(TRACK_COLOR);
        fillPaint.setColor(ACCENT);

        String label = "";
        try {
            int id = context.getResources().getIdentifier("app_name", "string", context.getPackageName());
            if (id != 0) label = context.getString(id);
        } catch (RuntimeException ignored) {
            // A missing app_name must not cost the launch; the lockup falls back to "Hub".
        }
        if (label.startsWith("Unbolt ")) label = label.substring("Unbolt ".length());
        if (label.trim().isEmpty()) label = "Hub";
        productName = label.trim().toUpperCase(java.util.Locale.ROOT);

        setBackgroundColor(BG);
        setFocusable(false);
        setFocusableInTouchMode(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setOnClickListener(v -> finish());
    }

    /** Arm the intro. The timeline starts on the first visible frame. */
    public void start(boolean reducedMotion, Runnable doneCallback) {
        this.onDone = doneCallback;
        this.forceReduced = reducedMotion;
        this.armed = true;
        Log.i(TAG, "armed");
        invalidate();
    }

    /** Evidence hook: draw the lockup as it looks at {@code timelineMs} and hold it. */
    public void freezeAt(long timelineMs) {
        if (timelineMs < 0) return;
        frozenAt = timelineMs;
        armed = false;
        done = true;
        invalidate();
    }

    private boolean useReducedMotion() {
        float scale = 1f;
        try {
            scale = Settings.Global.getFloat(
                    getContext().getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f);
        } catch (RuntimeException ignored) {
            // A locked-down device can refuse the read; assume motion is allowed.
        }
        return scale <= 0f;
    }

    private void ensureStarted() {
        if (!armed || start != 0L) return;
        start = SystemClock.uptimeMillis();
        Log.i(TAG, "start t=0 (" + (start - startUptime) + " ms after view creation, reduced=" + reduced + ")");
        if (reduced) {
            postDelayed(this::finish, (long) REDUCED_HOLD_MS);
            return;
        }
        Choreographer.getInstance().postFrameCallback(frameCallback);
    }

    private void finish() {
        if (done) return;
        done = true;
        Choreographer.getInstance().removeFrameCallback(frameCallback);
        Log.i(TAG, "end t=" + (start == 0L ? 0 : SystemClock.uptimeMillis() - start));
        if (onDone != null) onDone.run();
    }

    @Override
    protected void onDetachedFromWindow() {
        Choreographer.getInstance().removeFrameCallback(frameCallback);
        done = true;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        applyLayoutMetrics(w, h);
    }

    public void onWindowMetricsChanged(int w, int h) {
        if (w <= 0 || h <= 0) return;
        if (w == metricsW && h == metricsH) return;
        applyLayoutMetrics(w, h);
        invalidate();
    }

    private void applyLayoutMetrics(int width, int height) {
        if (width <= 0 || height <= 0) return;
        metricsW = width;
        metricsH = height;
        buildLockup(width, height);
        reduced = forceReduced || useReducedMotion();
    }

    /** The web design's px become dp, its font px become sp; the column is centred. */
    private void buildLockup(float fw, float fh) {
        density = getResources().getDisplayMetrics().density;
        float sd = getResources().getDisplayMetrics().scaledDensity;
        float d = density;
        cx = fw / 2f;

        float ringD = 116f * d;
        ringR = ringD * 0.475f;
        boltS = 60f * d / 128f;

        textPaint.setTextSize(26f * sd);
        textPaint.setLetterSpacing(0.22f);
        textPaint.getTextWidths(wordChars, 0, wordChars.length, wordWidths);
        float x = 0f;
        for (int i = 0; i < wordChars.length; i++) {
            wordX[i] = x;
            x += wordWidths[i];
        }
        wordWidth = x;

        tagPaint.setTextSize(13f * sd);
        tagPaint.setLetterSpacing(0.30f);
        captionPaint.setTextSize(10f * sd);
        captionPaint.setLetterSpacing(0.22f);

        Paint.FontMetrics wfm = textPaint.getFontMetrics();
        Paint.FontMetrics nfm = tagPaint.getFontMetrics();
        Paint.FontMetrics cfm = captionPaint.getFontMetrics();
        float wordH = wfm.descent - wfm.ascent;
        float nameH = nfm.descent - nfm.ascent;
        float capH = cfm.descent - cfm.ascent;

        ruleW = 42f * d;
        ruleH = Math.max(1.5f, 3f * d);
        progW = 120f * d;
        progH = Math.max(1f, 2f * d);

        float gapBolt = 20f * d;
        float gapName = 10f * d;
        float gapRule = 16f * d;
        float gapCaption = 12f * d;
        float gapProg = 16f * d;
        float lockupH = ringD + gapBolt + wordH + gapName + nameH + gapRule + ruleH
                + gapCaption + capH + gapProg + progH;

        float top = (fh - lockupH) / 2f;
        ringCy = top + ringD / 2f;
        float y = top + ringD + gapBolt;
        wordBase = y - wfm.ascent;
        y += wordH + gapName;
        nameBase = y - nfm.ascent;
        y += nameH + gapRule;
        ruleY = y + ruleH / 2f;
        y += ruleH + gapCaption;
        captionBase = y - cfm.ascent;
        y += capH + gapProg;
        progY = y + progH / 2f;

        stageShader = new RadialGradient(cx, ringCy, Math.min(fw, fh) * 0.39f,
                new int[]{STAGE_CENTER, BG}, new float[]{0f, 1f}, Shader.TileMode.CLAMP);
        bloomShader = new RadialGradient(cx, ringCy, 140f * d,
                new int[]{withAlpha(ACCENT, 0.30f), withAlpha(ACCENT, 0.12f), Color.TRANSPARENT},
                new float[]{0f, 0.38f, 0.70f}, Shader.TileMode.CLAMP);
        fillPaint.setShader(new LinearGradient(cx - progW / 2f, 0f, cx + progW / 2f, 0f,
                new int[]{withAlpha(ACCENT, 0f), ACCENT, 0xFFC6D2FF},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));

        ringRect.set(cx - ringR, ringCy - ringR, cx + ringR, ringCy + ringR);
        ringPaint.setStrokeWidth(Math.max(1f, 1.5f * d));
        glowPaint.setStrokeWidth(10f);
        bloomPaint.setShader(bloomShader);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        ensureStarted();
        float w = getWidth();
        float h = getHeight();
        float t = frozenAt >= 0 ? frozenAt : (start == 0L ? 0f : (float) (SystemClock.uptimeMillis() - start));

        stagePaint.setShader(stageShader);
        canvas.drawRect(0f, 0f, w, h, stagePaint);
        stagePaint.setShader(null);

        float pop = 0f;
        float bloomK = 0f;
        float ringK = 0f;
        float ringA = 0f;
        if (reduced) {
            pop = 1f;
            bloomK = 1f;
            ringK = 1f;
            ringA = 1f;
        } else {
            pop = Math.min(1f, t / POP_MS);
            bloomK = Math.min(1f, t / BLOOM_MS);
            if (t >= RIM_AT) {
                float k = Math.min(1f, (t - RIM_AT) / RIM_DUR);
                ringK = out(k);
                ringA = Math.min(1f, (t - RIM_AT) / RIM_IN_MS);
            }
        }

        if (bloomK > 0f) {
            float s = 0.84f + 0.16f * out(bloomK);
            canvas.save();
            canvas.translate(cx, ringCy);
            canvas.scale(s, s);
            bloomPaint.setAlpha((int) (255 * out(bloomK)));
            canvas.drawCircle(0f, 0f, 140f * density, bloomPaint);
            canvas.restore();
        }

        // Bolt: 60dp box, pop from 18dp below at 55 % scale, flat accent fill
        // with a soft accent glow (the design's drop-shadow).
        float popK = outBack(pop, 1.1f);
        float scale = 0.55f + 0.45f * popK;
        canvas.save();
        canvas.translate(cx, ringCy);
        canvas.translate(0f, 18f * density * (1f - popK));
        canvas.scale(scale, scale);
        canvas.scale(boltS, boltS);
        canvas.translate(-64f, -64f);
        glowPaint.setAlpha((int) (255 * 0.35f * pop));
        canvas.drawPath(boltPath, glowPaint);
        boltPaint.setAlpha((int) (255 * pop));
        canvas.drawPath(boltPath, boltPaint);
        canvas.restore();

        if (ringA > 0f) {
            ringPaint.setAlpha((int) (255 * ringA));
            canvas.drawArc(ringRect, -90f, 360f * ringK, false, ringPaint);
        }

        // UNBOLT letters, 18 ms apart from 440 ms.
        for (int i = 0; i < wordChars.length; i++) {
            float lt = reduced ? Float.MAX_VALUE : t - TEXT_AT - i * STAGGER;
            if (lt <= 0f) continue;
            float a = Math.min(1f, lt / LETTER_FADE_MS);
            float p = Math.min(1f, lt / LETTER_POP_MS);
            float rise = (26f * getResources().getDisplayMetrics().scaledDensity) * 0.38f * (1f - p);
            float lScale = 0.6f + 0.4f * outBack(p, 1.7f);
            float lx = cx - wordWidth / 2f + wordX[i];
            float lw = wordWidths[i];
            float centre = lx + lw / 2f;
            textPaint.setColor(TEXT_COLOR);
            textPaint.setAlpha((int) (255 * a));
            canvas.save();
            canvas.translate(centre, wordBase + rise);
            canvas.scale(lScale, lScale);
            canvas.drawText(wordChars, i, 1, -lw / 2f, 0f, textPaint);
            canvas.restore();
        }
        textPaint.setAlpha(255);

        // Product name, 640 ms over 260 ms.
        float nameK = reduced ? 1f : Math.max(0f, Math.min(1f, (t - TAG_AT) / TAG_DUR));
        if (nameK > 0f) {
            float e = out(nameK);
            tagPaint.setColor(ACCENT);
            tagPaint.setAlpha((int) (255 * e));
            canvas.drawText(productName, cx, nameBase + 10f * density * (1f - e), tagPaint);
        }

        // Accent rule, 720-940 ms, out from the centre.
        float ruleK = reduced ? 1f : Math.max(0f, Math.min(1f, (t - RULE_AT) / RULE_MS));
        if (ruleK > 0f) {
            float e = out(ruleK);
            rulePaint.setAlpha((int) (255 * e));
            float half = ruleW * 0.5f * e;
            canvas.drawRect(cx - half, ruleY - ruleH / 2f, cx + half, ruleY + ruleH / 2f, rulePaint);
        }

        // Caption, 780-960 ms.
        float capK = reduced ? 1f : Math.max(0f, Math.min(1f, (t - CAPTION_AT) / CAPTION_MS));
        if (capK > 0f) {
            float e = out(capK);
            captionPaint.setColor(DIM);
            captionPaint.setAlpha((int) (255 * e));
            canvas.drawText(CAPTION, cx, captionBase + 6f * density * (1f - e), captionPaint);
        }

        // Progress: track at 860, fill 900-1220.
        float trackA = reduced ? 1f : Math.max(0f, Math.min(1f, (t - TRACK_AT) / TRACK_MS));
        if (trackA > 0f) {
            float left = cx - progW / 2f;
            trackPaint.setAlpha((int) (255 * trackA * 0.55f));
            canvas.drawRect(left, progY - progH / 2f, left + progW, progY + progH / 2f, trackPaint);
            float fillK = reduced ? 1f : Math.max(0f, Math.min(1f, (t - FILL_AT) / FILL_MS));
            if (fillK > 0f) {
                fillPaint.setAlpha((int) (255 * trackA));
                canvas.drawRect(left, progY - progH / 2f, left + progW * fillK, progY + progH / 2f, fillPaint);
                fillPaint.setAlpha(255);
            }
        }
    }
}
