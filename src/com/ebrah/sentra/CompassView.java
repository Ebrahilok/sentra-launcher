package com.ebrah.sentra;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.View;

/** Small compass: the dial turns so the top marker always shows the car's heading. */
public class CompassView extends View {
    private float target = 0f, shown = 0f;
    private boolean valid = false;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    public CompassView(Context c) { super(c); }

    public void setBearing(float deg, boolean valid) {
        this.valid = valid;
        target = deg;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        Theme t = Theme.T;
        float w = getWidth(), h = getHeight(), cx = w / 2f, cy = h / 2f;
        float r = Math.min(w, h) / 2f - 3;

        // shortest-path smooth rotation
        float diff = ((target - shown + 540f) % 360f) - 180f;
        shown = (shown + diff * 0.2f + 360f) % 360f;
        if (Math.abs(diff) > 0.3f) postInvalidateOnAnimation();

        p.setStyle(Paint.Style.FILL);
        p.setColor(t.card);
        c.drawCircle(cx, cy, r, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2f);
        p.setColor(t.cardStroke);
        c.drawCircle(cx, cy, r, p);

        c.save();
        c.rotate(-shown, cx, cy);
        // minor ticks
        for (int i = 0; i < 36; i++) {
            boolean card = i % 9 == 0;
            if (card) continue;
            p.setStrokeWidth(1.5f);
            p.setColor(t.tickOff);
            float a = (float) Math.toRadians(i * 10);
            float r1 = r - 3, r2 = r - (i % 3 == 0 ? 9 : 6);
            c.drawLine(cx + (float) Math.sin(a) * r1, cy - (float) Math.cos(a) * r1,
                    cx + (float) Math.sin(a) * r2, cy - (float) Math.cos(a) * r2, p);
        }
        // cardinal letters
        p.setStyle(Paint.Style.FILL);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        p.setTextSize(r * 0.34f);
        String[] L = {"N", "E", "S", "O"};
        for (int i = 0; i < 4; i++) {
            float a = (float) Math.toRadians(i * 90);
            float rr = r * 0.66f;
            float x = cx + (float) Math.sin(a) * rr, y = cy - (float) Math.cos(a) * rr;
            c.save();
            c.rotate(i * 90, x, y);
            p.setColor(i == 0 ? 0xFFC0392B : t.text);
            c.drawText(L[i], x, y + p.getTextSize() * 0.36f, p);
            c.restore();
        }
        c.restore();

        // fixed heading marker (the car) at the centre
        path.reset();
        path.moveTo(cx, cy - r * 0.30f);
        path.lineTo(cx + r * 0.17f, cy + r * 0.20f);
        path.lineTo(cx, cy + r * 0.10f);
        path.lineTo(cx - r * 0.17f, cy + r * 0.20f);
        path.close();
        p.setColor(valid ? t.accent : t.tickOff);
        c.drawPath(path, p);
        // top index notch
        path.reset();
        path.moveTo(cx, cy - r + 1);
        path.lineTo(cx - 5, cy - r - 5);
        path.lineTo(cx + 5, cy - r - 5);
        path.close();
        c.drawPath(path, p);
    }
}
