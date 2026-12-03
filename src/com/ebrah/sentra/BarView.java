package com.ebrah.sentra;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.view.View;

/** Thin champagne progress bar for the current track. */
public class BarView extends View {
    private float frac = 0f;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    public BarView(Context c) { super(c); }

    public void setFraction(float f) {
        f = Math.max(0f, Math.min(1f, f));
        if (f != frac) { frac = f; invalidate(); }
    }

    @Override
    protected void onDraw(Canvas c) {
        Theme t = Theme.T;
        float w = getWidth(), h = getHeight(), r = h / 2f;
        p.setShader(null);
        p.setColor(t.track);
        c.drawRoundRect(0, 0, w, h, r, r, p);
        if (frac > 0) {
            p.setShader(new LinearGradient(0, 0, w, 0, t.accentLight, t.accent, Shader.TileMode.CLAMP));
            c.drawRoundRect(0, 0, Math.max(h, w * frac), h, r, r, p);
        }
    }
}
