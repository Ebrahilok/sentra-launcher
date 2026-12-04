package com.ebrah.sentra;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Hand-drawn line icons so the whole UI shares one visual language. Drawn on a 100x100 grid. */
public class Glyph extends View {
    public static final int NAV = 0, WAZE = 1, CARPLAY = 2, AUTO = 3, PHONE = 4, RADIO = 5,
            MUSIC = 6, GRID = 7, GEAR = 8, PREV = 9, PLAY = 10, PAUSE = 11, NEXT = 12,
            CLOSE = 13, VIDEO = 14, FUEL = 15, SUN = 16, MOON = 17, AUTO_MODE = 18,
            HANGUP = 19, KEYPAD = 20, HANDSET = 21, CAR_AUDIO = 22,
            SEARCH = 23, HOME = 24, SPEAKER = 25, SPEAKER_OFF = 26, STAR = 27, TARGET = 28, PIN = 29, CLOCK = 30;

    private int type;
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path p = new Path();
    private final RectF r = new RectF();

    public Glyph(Context c, int type, int color) {
        super(c);
        this.type = type;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        fill.setStyle(Paint.Style.FILL);
        setColor(color);
    }

    public void setColor(int color) {
        stroke.setColor(color);
        fill.setColor(color);
        invalidate();
    }

    public void setType(int t) {
        if (t != type) { type = t; invalidate(); }
    }

    @Override
    protected void onDraw(Canvas c) {
        float s = Math.min(getWidth(), getHeight()) / 100f;
        c.save();
        c.translate((getWidth() - 100 * s) / 2f, (getHeight() - 100 * s) / 2f);
        c.scale(s, s);
        stroke.setStrokeWidth(7f);
        p.reset();
        switch (type) {
            case NAV:
                p.moveTo(50, 10); p.lineTo(82, 88); p.lineTo(50, 70); p.lineTo(18, 88); p.close();
                c.drawPath(p, stroke);
                break;
            case WAZE:
                r.set(18, 18, 86, 76); c.drawRoundRect(r, 34, 30, stroke);
                c.drawCircle(42, 42, 5, fill); c.drawCircle(64, 42, 5, fill);
                r.set(40, 44, 66, 64); c.drawArc(r, 20, 140, false, stroke);
                c.drawCircle(34, 84, 6, fill); c.drawCircle(70, 84, 6, fill);
                break;
            case CARPLAY:
                r.set(12, 18, 88, 82); c.drawRoundRect(r, 18, 18, stroke);
                p.moveTo(42, 36); p.lineTo(64, 50); p.lineTo(42, 64); p.close();
                c.drawPath(p, fill);
                break;
            case AUTO:
                p.moveTo(16, 84); p.lineTo(50, 14); p.lineTo(84, 84);
                p.moveTo(32, 62); p.lineTo(68, 62);
                c.drawPath(p, stroke);
                break;
            case HANGUP:
                // the same handset lying down (rotated 135 degrees)
                c.rotate(135, 50, 50);
                // fall through
            case PHONE:
                // classic handset
                p.moveTo(24, 14); p.lineTo(38, 14); p.lineTo(44, 32); p.lineTo(34, 40);
                p.cubicTo(40, 54, 46, 60, 60, 66);
                p.lineTo(68, 56); p.lineTo(86, 62); p.lineTo(86, 76);
                p.cubicTo(86, 82, 82, 86, 76, 86);
                p.cubicTo(44, 84, 16, 56, 14, 24);
                p.cubicTo(14, 18, 18, 14, 24, 14);
                p.close();
                c.drawPath(p, stroke);
                break;
            case RADIO:
                c.drawCircle(50, 52, 7, fill);
                r.set(30, 32, 70, 72); c.drawArc(r, 140, 80, false, stroke); c.drawArc(r, -40, 80, false, stroke);
                r.set(12, 14, 88, 90); c.drawArc(r, 140, 80, false, stroke); c.drawArc(r, -40, 80, false, stroke);
                break;
            case MUSIC:
                stroke.setStrokeWidth(7f);
                c.drawLine(38, 72, 38, 22, stroke); c.drawLine(78, 64, 78, 14, stroke);
                stroke.setStrokeWidth(10f);
                c.drawLine(38, 22, 78, 14, stroke);
                c.drawCircle(28, 74, 11, fill); c.drawCircle(68, 66, 11, fill);
                break;
            case GRID:
                for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) {
                    float x = 16 + i * 26, y = 16 + j * 26;
                    r.set(x, y, x + 16, y + 16);
                    c.drawRoundRect(r, 5, 5, fill);
                }
                break;
            case GEAR:
                c.drawCircle(50, 50, 13, stroke);
                stroke.setStrokeWidth(12f);
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI / 4 * i;
                    c.drawLine((float) (50 + 26 * Math.cos(a)), (float) (50 + 26 * Math.sin(a)),
                            (float) (50 + 36 * Math.cos(a)), (float) (50 + 36 * Math.sin(a)), stroke);
                }
                stroke.setStrokeWidth(8f);
                c.drawCircle(50, 50, 27, stroke);
                break;
            case PREV:
                p.moveTo(80, 18); p.lineTo(34, 50); p.lineTo(80, 82); p.close();
                c.drawPath(p, fill);
                r.set(18, 18, 30, 82); c.drawRoundRect(r, 4, 4, fill);
                break;
            case NEXT:
                p.moveTo(20, 18); p.lineTo(66, 50); p.lineTo(20, 82); p.close();
                c.drawPath(p, fill);
                r.set(70, 18, 82, 82); c.drawRoundRect(r, 4, 4, fill);
                break;
            case PLAY:
                p.moveTo(30, 16); p.lineTo(84, 50); p.lineTo(30, 84); p.close();
                c.drawPath(p, fill);
                break;
            case PAUSE:
                r.set(24, 16, 42, 84); c.drawRoundRect(r, 5, 5, fill);
                r.set(58, 16, 76, 84); c.drawRoundRect(r, 5, 5, fill);
                break;
            case CLOSE:
                stroke.setStrokeWidth(9f);
                c.drawLine(24, 24, 76, 76, stroke); c.drawLine(76, 24, 24, 76, stroke);
                break;
            case FUEL:
                r.set(16, 14, 58, 88); c.drawRoundRect(r, 8, 8, stroke);
                r.set(25, 24, 49, 44); c.drawRoundRect(r, 3, 3, fill);
                p.moveTo(58, 46); p.lineTo(70, 46); p.lineTo(70, 74);
                p.cubicTo(70, 84, 84, 84, 84, 74);
                p.lineTo(84, 34); p.lineTo(72, 22);
                c.drawPath(p, stroke);
                break;
            case SUN:
                c.drawCircle(50, 50, 16, stroke);
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI / 4 * i;
                    c.drawLine((float) (50 + 28 * Math.cos(a)), (float) (50 + 28 * Math.sin(a)),
                            (float) (50 + 40 * Math.cos(a)), (float) (50 + 40 * Math.sin(a)), stroke);
                }
                break;
            case MOON:
                p.addCircle(50, 50, 34, Path.Direction.CW);
                Path cut = new Path();
                cut.addCircle(68, 36, 28, Path.Direction.CW);
                p.op(cut, Path.Op.DIFFERENCE);
                c.drawPath(p, fill);
                break;
            case AUTO_MODE:
                // half sun / half moon
                c.drawCircle(50, 50, 30, stroke);
                r.set(20, 20, 80, 80);
                c.drawArc(r, 90, 180, true, fill);
                break;
            case SEARCH:
                c.drawCircle(42, 42, 24, stroke);
                stroke.setStrokeWidth(10f);
                c.drawLine(60, 60, 84, 84, stroke);
                break;
            case HOME:
                p.moveTo(14, 48); p.lineTo(50, 16); p.lineTo(86, 48);
                p.moveTo(24, 40); p.lineTo(24, 84); p.lineTo(76, 84); p.lineTo(76, 40);
                c.drawPath(p, stroke);
                r.set(42, 60, 58, 84); c.drawRect(r, fill);
                break;
            case SPEAKER:
            case SPEAKER_OFF:
                p.moveTo(14, 38); p.lineTo(30, 38); p.lineTo(50, 18); p.lineTo(50, 82); p.lineTo(30, 62); p.lineTo(14, 62); p.close();
                c.drawPath(p, fill);
                if (type == SPEAKER) {
                    r.set(46, 32, 70, 68); c.drawArc(r, -50, 100, false, stroke);
                    r.set(46, 18, 88, 82); c.drawArc(r, -50, 100, false, stroke);
                } else {
                    c.drawLine(62, 36, 86, 64, stroke); c.drawLine(86, 36, 62, 64, stroke);
                }
                break;
            case STAR:
                for (int i = 0; i < 10; i++) {
                    double a = -Math.PI / 2 + Math.PI / 5 * i;
                    float rr = i % 2 == 0 ? 40 : 17;
                    float x = (float) (50 + rr * Math.cos(a)), y = (float) (54 + rr * Math.sin(a));
                    if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
                }
                p.close();
                c.drawPath(p, stroke);
                break;
            case TARGET:
                c.drawCircle(50, 50, 26, stroke);
                c.drawCircle(50, 50, 8, fill);
                c.drawLine(50, 8, 50, 22, stroke); c.drawLine(50, 78, 50, 92, stroke);
                c.drawLine(8, 50, 22, 50, stroke); c.drawLine(78, 50, 92, 50, stroke);
                break;
            case PIN:
                p.moveTo(50, 90);
                p.cubicTo(40, 70, 20, 56, 20, 38);
                p.arcTo(20, 8, 80, 68, 180, 180, false);
                p.cubicTo(80, 56, 60, 70, 50, 90);
                c.drawPath(p, stroke);
                c.drawCircle(50, 38, 9, fill);
                break;
            case CLOCK:
                c.drawCircle(50, 50, 36, stroke);
                c.drawLine(50, 50, 50, 28, stroke); c.drawLine(50, 50, 66, 58, stroke);
                break;
            case VIDEO:
                r.set(10, 26, 66, 74); c.drawRoundRect(r, 10, 10, stroke);
                p.moveTo(70, 44); p.lineTo(90, 32); p.lineTo(90, 68); p.lineTo(70, 56); p.close();
                c.drawPath(p, stroke);
                break;
            case KEYPAD:
                for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) c.drawCircle(26 + 24 * j, 16 + 22 * i, 7, fill);
                c.drawCircle(50, 84, 7, fill);
                break;
            case HANDSET:
                // a mobile phone: the call goes to the phone itself
                r.set(30, 10, 70, 90); c.drawRoundRect(r, 9, 9, stroke);
                c.drawLine(44, 78, 56, 78, stroke);
                break;
            case CAR_AUDIO:
                // speaker with sound waves: the call goes to the car
                p.moveTo(14, 38); p.lineTo(30, 38); p.lineTo(50, 20); p.lineTo(50, 80); p.lineTo(30, 62); p.lineTo(14, 62); p.close();
                c.drawPath(p, stroke);
                r.set(46, 34, 70, 66); c.drawArc(r, -50, 100, false, stroke);
                r.set(46, 20, 90, 80); c.drawArc(r, -50, 100, false, stroke);
                break;
        }
        c.restore();
    }
}
