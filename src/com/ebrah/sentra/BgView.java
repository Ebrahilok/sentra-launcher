package com.ebrah.sentra;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/** Soft luxury backdrop: smooth gradient, a satin sheen band and a faint champagne glow. */
public class BgView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public BgView(Context c) { super(c); }

    @Override
    protected void onDraw(Canvas c) {
        Theme t = Theme.T;
        int w = getWidth(), h = getHeight();
        paint.setShader(new LinearGradient(0, 0, w * 0.3f, h, t.bgTop, t.bgBottom, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, paint);

        // satin sheen: a wide diagonal highlight band
        paint.setShader(new LinearGradient(w * 0.15f, 0, w * 0.75f, h,
                new int[]{0x00FFFFFF, t.sheen, 0x00FFFFFF}, new float[]{0.2f, 0.5f, 0.8f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, paint);

        paint.setShader(new RadialGradient(w * 0.85f, -h * 0.1f, w * 0.55f,
                t.glow, t.glow & 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, paint);
        paint.setShader(null);
    }
}
