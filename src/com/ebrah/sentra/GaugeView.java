package com.ebrah.sentra;

import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.view.View;

/** Watch-style GPS speedometer: fine ticks, champagne arc, large readout. */
public class GaugeView extends View {
    private static final float MAX = 180f, START = 135f, SWEEP = 270f;

    private float target = 0f, shown = 0f;
    private boolean hasFix = false;
    private String heading = "--";

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final Matrix m = new Matrix();

    public GaugeView(Context c) {
        super(c);
        setLayerType(LAYER_TYPE_SOFTWARE, null);
        track.setStyle(Paint.Style.STROKE);
        track.setStrokeCap(Paint.Cap.ROUND);
        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeCap(Paint.Cap.ROUND);
        glow.setStyle(Paint.Style.STROKE);
        glow.setStrokeCap(Paint.Cap.ROUND);
        glow.setMaskFilter(new BlurMaskFilter(14, BlurMaskFilter.Blur.NORMAL));
        tick.setStrokeCap(Paint.Cap.ROUND);
        text.setTextAlign(Paint.Align.CENTER);
    }

    public void setSpeed(float kmh, boolean fix, String heading) {
        target = Math.max(0, Math.min(MAX, kmh));
        hasFix = fix;
        this.heading = heading;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        Theme t = Theme.T;
        float w = getWidth(), h = getHeight();
        float cx = w / 2f, cy = h * 0.53f;
        float rad = Math.min(w, h) * 0.40f;
        float sw = rad * 0.06f;
        oval.set(cx - rad, cy - rad, cx + rad, cy + rad);

        shown += (target - shown) * 0.18f;
        if (Math.abs(target - shown) < 0.05f) shown = target; else postInvalidateOnAnimation();
        float frac = shown / MAX;

        track.setColor(t.track);
        track.setStrokeWidth(sw);
        c.drawArc(oval, START, SWEEP, false, track);

        SweepGradient g = new SweepGradient(cx, cy,
                new int[]{t.accentDeep, t.accentDeep, t.accent, t.accentLight, t.accentDeep},
                new float[]{0f, 0.05f, 0.4f, 0.75f, 1f});
        m.setRotate(START - 4, cx, cy);
        g.setLocalMatrix(m);
        arc.setShader(g);
        arc.setStrokeWidth(sw);
        if (frac > 0.003f) {
            if (!t.day) {
                glow.setShader(g);
                glow.setStrokeWidth(sw * 1.8f);
                glow.setAlpha(150);
                c.drawArc(oval, START, SWEEP * frac, false, glow);
            }
            c.drawArc(oval, START, SWEEP * frac, false, arc);
        }

        // fine watch-style ticks every 5 km/h
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        text.setTextSize(rad * 0.115f);
        for (int v = 0; v <= MAX; v += 5) {
            double a = Math.toRadians(START + SWEEP * v / MAX);
            boolean major = v % 30 == 0, mid = v % 10 == 0;
            float r1 = rad - sw * 1.5f;
            float r2 = r1 - (major ? rad * 0.11f : mid ? rad * 0.06f : rad * 0.035f);
            tick.setStrokeWidth(major ? 3.5f : mid ? 2f : 1.5f);
            tick.setColor(v <= shown && hasFix ? t.accent : (major ? t.tickOn : t.tickOff));
            c.drawLine(cx + (float) Math.cos(a) * r1, cy + (float) Math.sin(a) * r1,
                    cx + (float) Math.cos(a) * r2, cy + (float) Math.sin(a) * r2, tick);
            if (major) {
                float r3 = r2 - rad * 0.13f;
                text.setColor(t.tickLabel);
                c.drawText(String.valueOf(v), cx + (float) Math.cos(a) * r3,
                        cy + (float) Math.sin(a) * r3 + text.getTextSize() * 0.35f, text);
            }
        }

        // readout
        text.setTypeface(Typeface.create(t.day ? "sans-serif" : "sans-serif-light", Typeface.NORMAL));
        text.setTextSize(rad * 0.62f);
        text.setColor(t.text);
        c.drawText(hasFix ? String.valueOf(Math.round(shown)) : "--", cx, cy + rad * 0.18f, text);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        text.setTextSize(rad * 0.12f);
        text.setColor(t.accent);
        text.setLetterSpacing(0.35f);
        c.drawText("KM/H", cx, cy + rad * 0.42f, text);
        text.setLetterSpacing(0f);

        text.setTextSize(rad * 0.15f);
        text.setColor(t.text);
        c.drawText(heading, cx, cy + rad * 0.86f, text);
        text.setTextSize(rad * 0.095f);
        text.setColor(hasFix ? t.ok : t.warn);
        text.setLetterSpacing(0.15f);
        c.drawText(hasFix ? "● GPS CONECTADO" : "● BUSCANDO GPS", cx, cy + rad * 1.05f, text);
        text.setLetterSpacing(0f);
    }
}
