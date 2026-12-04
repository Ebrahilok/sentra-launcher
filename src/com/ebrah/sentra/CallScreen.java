package com.ebrah.sentra;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * Our own call screen, drawn as an overlay above the BT app's PhoneCallActivity (which keeps handling the call
 * underneath). Needs the "draw over other apps" permission, granted once with adb:
 * appops set com.ebrah.sentra SYSTEM_ALERT_WINDOW allow
 * Without it nothing is drawn and the stock screen is used.
 */
final class CallScreen implements BtLink.CallListener {
    private enum State { NONE, INCOMING, OUTGOING, TALKING, ENDED }

    private static final int RED = 0xFFDC2626, RED_DEEP = 0xFFB91C1C, GREEN = 0xFF16A34A, GREEN_DEEP = 0xFF15803D;

    private final Context ctx;
    private final BtLink link;
    private final WindowManager wm;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private State state = State.NONE;
    private String number = "";
    private long talkingSince;
    private boolean inCar = true, keypadOpen;
    private final StringBuilder typed = new StringBuilder();

    private FrameLayout root;
    private TextView vName, vNumber, vStatus, vInitials, vTyped;
    private LinearLayout buttons;
    private View keypad;

    CallScreen(Context c, BtLink link) {
        ctx = c.getApplicationContext();
        this.link = link;
        wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
    }

    // ── call events ──
    @Override public void onIncoming(String n) { begin(State.INCOMING, n); }

    @Override public void onOutgoing(String n) {
        if (state == State.TALKING) { setNumber(n); return; } // the module repeats the number during the call
        begin(State.OUTGOING, n);
    }

    @Override public void onTalking(String n) {
        if (state != State.TALKING) { talkingSince = SystemClock.elapsedRealtime(); }
        begin(State.TALKING, n);
    }

    @Override public void onHangUp() {
        if (state == State.NONE) return;
        state = State.ENDED;
        render();
        ui.removeCallbacks(hide);
        ui.postDelayed(hide, 1500);
    }

    @Override public void onAudioInCar(boolean car) { inCar = car; if (root != null) render(); }

    private void begin(State s, String n) {
        ui.removeCallbacks(hide);
        if (state == State.NONE || state == State.ENDED) { typed.setLength(0); keypadOpen = false; inCar = true; }
        state = s;
        setNumber(n);
        show();
        render();
    }

    private void setNumber(String n) { if (n != null && !n.trim().isEmpty()) number = n.trim(); }

    // ── window ──
    private void show() {
        if (root != null) return;
        if (!Settings.canDrawOverlays(ctx)) {
            android.util.Log.w("SentraBT", "call screen: no overlay permission (appops SYSTEM_ALERT_WINDOW)");
            return;
        }
        build();
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_FULLSCREEN,
                PixelFormat.OPAQUE);
        try { wm.addView(root, lp); } catch (Exception e) { android.util.Log.w("SentraBT", "call screen", e); root = null; return; }
        ui.post(tick);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (root == null) return;
            if (state == State.TALKING) vStatus.setText(statusText());
            ui.postDelayed(this, 1000);
        }
    };
    private final Runnable hide = this::hideNow;

    private void hideNow() {
        state = State.NONE;
        ui.removeCallbacks(tick);
        if (root != null) { try { wm.removeView(root); } catch (Exception ignored) { } root = null; }
    }


    // ── layout ──
    private void build() {
        Theme t = Theme.T;
        root = new FrameLayout(ctx);
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{t.bgTop, t.bgBottom}));
        // swallow touches so nothing underneath is pressed by accident
        root.setOnClickListener(v -> { });

        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(px(56), px(40), px(56), px(40));
        root.addView(row, new FrameLayout.LayoutParams(-1, -1));

        // left: who and how long
        LinearLayout info = new LinearLayout(ctx);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(info, new LinearLayout.LayoutParams(0, -1, 1f));

        vInitials = text("", 56, t.playFg, "sans-serif-light");
        vInitials.setGravity(Gravity.CENTER);
        GradientDrawable avatar = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{t.accentLight, t.accentDeep});
        avatar.setShape(GradientDrawable.OVAL);
        vInitials.setBackground(avatar);
        info.addView(vInitials, new LinearLayout.LayoutParams(px(150), px(150)));

        vStatus = text("", 20, t.accent, "sans-serif-medium");
        vStatus.setLetterSpacing(0.12f);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-2, -2);
        sp.topMargin = px(30);
        info.addView(vStatus, sp);

        vName = text("", 52, t.text, "sans-serif-light");
        vName.setSingleLine(true);
        vName.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(vName, new LinearLayout.LayoutParams(-1, -2));

        vNumber = text("", 24, t.muted, "sans-serif");
        info.addView(vNumber, new LinearLayout.LayoutParams(-2, -2));

        buttons = new LinearLayout(ctx);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
        bp.topMargin = px(44);
        info.addView(buttons, bp);

        // right: keypad (only while open)
        keypad = buildKeypad(t);
        row.addView(keypad, new LinearLayout.LayoutParams(px(420), -1));
    }

    private View buildKeypad(Theme t) {
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(px(24), px(16), px(24), px(16));
        col.setBackground(card(t));

        vTyped = text("", 34, t.text, "sans-serif-light");
        vTyped.setGravity(Gravity.CENTER);
        vTyped.setSingleLine(true);
        vTyped.setEllipsize(TextUtils.TruncateAt.START);
        col.addView(vTyped, new LinearLayout.LayoutParams(-1, px(56)));

        GridLayout g = new GridLayout(ctx);
        g.setColumnCount(3);
        String keys = "123456789*0#";
        for (int i = 0; i < keys.length(); i++) {
            char k = keys.charAt(i);
            TextView b = text(String.valueOf(k), 32, t.text, "sans-serif-light");
            b.setGravity(Gravity.CENTER);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(t.track);
            b.setBackground(bg);
            b.setOnClickListener(v -> { typed.append(k); vTyped.setText(typed); link.dtmf(k); });
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = px(86); lp.height = px(86);
            lp.setMargins(px(10), px(6), px(10), px(6));
            g.addView(b, lp);
        }
        col.addView(g, new LinearLayout.LayoutParams(-2, -2));
        return col;
    }

    private void render() {
        if (root == null) return;
        Theme t = Theme.T;
        String name = Contacts.name(ctx, number);
        vName.setText(name != null ? name : (number.isEmpty() ? "Número privado" : pretty(number)));
        vNumber.setText(name != null ? pretty(number) : "");
        vNumber.setVisibility(name != null ? View.VISIBLE : View.GONE);
        vInitials.setText(initials(name));
        vStatus.setText(statusText());
        vStatus.setTextColor(state == State.ENDED ? RED : t.accent);
        keypad.setVisibility(keypadOpen && state == State.TALKING ? View.VISIBLE : View.GONE);

        buttons.removeAllViews();
        switch (state) {
            case INCOMING:
                buttons.addView(round(Glyph.HANGUP, "Rechazar", RED, RED_DEEP, Color.WHITE, 120, v -> link.hangUp()));
                buttons.addView(gap(56));
                buttons.addView(round(Glyph.PHONE, "Contestar", GREEN, GREEN_DEEP, Color.WHITE, 120, v -> link.answer()));
                break;
            case OUTGOING:
            case TALKING:
                if (state == State.TALKING) {
                    buttons.addView(round(Glyph.KEYPAD, keypadOpen ? "Ocultar" : "Teclado", t.card, t.cardBottom, t.glyph, 92,
                            v -> { keypadOpen = !keypadOpen; render(); }));
                    buttons.addView(gap(28));
                    buttons.addView(round(inCar ? Glyph.HANDSET : Glyph.CAR_AUDIO, inCar ? "Al teléfono" : "Al carro",
                            t.card, t.cardBottom, t.glyph, 92, v -> { inCar = !inCar; link.transfer(!inCar); render(); }));
                    buttons.addView(gap(28));
                }
                buttons.addView(round(Glyph.HANGUP, "Colgar", RED, RED_DEEP, Color.WHITE, 120, v -> link.hangUp()));
                break;
            default:
                break;
        }
    }

    private String statusText() {
        switch (state) {
            case INCOMING: return "LLAMADA ENTRANTE";
            case OUTGOING: return "LLAMANDO…";
            case TALKING:
                long s = Math.max(0, (SystemClock.elapsedRealtime() - talkingSince) / 1000);
                return String.format(Locale.US, "EN LLAMADA · %d:%02d", s / 60, s % 60) + (inCar ? "" : " · EN EL TELÉFONO");
            case ENDED: return "LLAMADA TERMINADA";
            default: return "";
        }
    }

    // ── small helpers ──
    private View round(int glyph, String label, int top, int bottom, int fg, int sizeDp, View.OnClickListener click) {
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        FrameLayout circle = new FrameLayout(ctx);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
        bg.setShape(GradientDrawable.OVAL);
        bg.setStroke(px(1), Theme.T.cardStroke);
        circle.setBackground(bg);
        circle.setElevation(px(6));
        Glyph g = new Glyph(ctx, glyph, fg);
        int pad = px(sizeDp * 3 / 10);
        circle.addView(g, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout.LayoutParams glp = (FrameLayout.LayoutParams) g.getLayoutParams();
        glp.setMargins(pad, pad, pad, pad);
        circle.setOnClickListener(click);
        col.addView(circle, new LinearLayout.LayoutParams(px(sizeDp), px(sizeDp)));
        TextView l = text(label, 17, Theme.T.muted, "sans-serif-medium");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = px(10);
        col.addView(l, lp);
        return col;
    }

    private View gap(int dp) {
        View v = new View(ctx);
        v.setLayoutParams(new LinearLayout.LayoutParams(px(dp), 1));
        return v;
    }

    private GradientDrawable card(Theme t) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{t.card, t.cardBottom});
        d.setCornerRadius(px(28));
        d.setStroke(px(1), t.cardStroke);
        return d;
    }

    private TextView text(String s, int sp, int color, String family) {
        TextView v = new TextView(ctx);
        v.setText(s);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        v.setTextColor(color);
        v.setTypeface(Typeface.create(family, Typeface.NORMAL));
        v.setIncludeFontPadding(false);
        return v;
    }

    private int px(int dp) { return Math.round(dp * ctx.getResources().getDisplayMetrics().density); }

    private static String initials(String name) {
        if (name == null || name.trim().isEmpty()) return "#";
        String[] w = name.trim().split("\\s+");
        String s = w[0].substring(0, 1) + (w.length > 1 ? w[w.length - 1].substring(0, 1) : "");
        return s.toUpperCase(Locale.ROOT);
    }

    /** 6671234567 -> 667 123 4567 (Mexican 10-digit numbers); anything else as it came. */
    private static String pretty(String n) {
        String d = n.replaceAll("[^0-9]", "");
        if (d.length() > 10 && d.startsWith("52")) d = d.substring(d.length() - 10);
        if (d.length() != 10) return n;
        return d.substring(0, 3) + " " + d.substring(3, 6) + " " + d.substring(6);
    }
}
