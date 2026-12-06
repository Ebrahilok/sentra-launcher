package com.ebrah.sentra;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.IntentFilter;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int MODE_AUTO = 0, MODE_DAY = 1, MODE_NIGHT = 2;

    private float k = 1f; // layout scale (designed for 1280 px wide)
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Locale es = new Locale("es", "MX");
    private final ExecutorService bg = Executors.newSingleThreadExecutor();

    private TextView clock, day, date, greeting;
    private GaugeView gauge;
    private CompassView compass;
    private MapTileView map;
    private TextView compactSpeed, compactTitle, mapInfo, noticePopup; private ImageView compactArt;
    private PlaceSearch.Place selectedPlace; private long seenNoticeAt;
    private TextView mapStreet, mapArea;
    private TextView mSource, mTitle, mArtist, mElapsed, mDuration;
    private ImageView mArt;
    private Bitmap btArt;
    private String btArtArtist, btArtTitle, btArtKey = "", btArtRequested = "";
    private Glyph mPlayGlyph, modeGlyph;
    private BarView mBar;
    private FrameLayout drawer;
    private LinearLayout drawerGrid;
    private TextView drawerCount;
    private TextView fuelMain, fuelSub;
    // engine (OBD-II) sheet and dock tile
    private TextView[] mVal, mUnit;
    private TextView mTrip, mCodes, mDockLabel;
    private long hotWarnedAt;
    private static boolean serviceWarned;
    private TextView serviceOdometer;
    private final TextView[] serviceStates = new TextView[Maintenance.SERVICE_COUNT];
    private final TextView[] serviceDetails = new TextView[Maintenance.SERVICE_COUNT];
    private final View[] serviceRows = new View[Maintenance.SERVICE_COUNT];
    // The head unit has no ACC signal exposed to the launcher.
    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            serviceWarned = false;
        }
    };

    // floating mini widgets (Bluetooth / Radio / USB)
    private FrameLayout sheet;
    private FrameLayout sheetCard;
    private String sheetKind = "";
    private TextView sFreq, sSub, sTitle, sArtist;
    private Glyph sPlay;
    private ImageView sArt;
    private BarView sScale;
    private android.content.BroadcastReceiver btReceiver;
    private final android.content.BroadcastReceiver companionArtReceiver = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (btArt == null) onAudioChanged();
        }
    };
    private BtLink btLink;
    private android.content.BroadcastReceiver wheelReceiver;
    private int btAsk; // ticks until the next song-info request
    private enum Src { NONE, SESSION, BT, RADIO }
    private Src src = Src.NONE;

    private MediaSessionManager msm;
    private MediaController controller;
    private LocationManager lm;
    private long lastFixAt = 0;
    private float lastSpeed = 0, lastBearing = 0;
    private boolean bearingValid = false;
    private String lastHeading = "--";
    private double lat = MapTileView.CULIACAN_LAT, lon = MapTileView.CULIACAN_LON;
    private Location lastGeocoded;
    private long lastGeocodeAt = 0;
    private String street = "Culiacán", area = "Sinaloa, México";

    // ───────────────────────────── lifecycle ─────────────────────────────

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        k = getResources().getDisplayMetrics().widthPixels / 1280f;
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        Theme.T = resolveTheme();
        setContentView(buildUi());
        msm = (MediaSessionManager) getSystemService(MEDIA_SESSION_SERVICE);
        lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, 1);
        }
        TripService.start(this);
        CompanionServer.start(this);
        registerReceiver(companionArtReceiver, new android.content.IntentFilter("com.ebrah.sentra.COMPANION_ART"));
        try { ObdService.start(this); } catch (RuntimeException e) { /* the launcher must never fall over */ }
        btReceiver = CarAudio.registerBt(this, this::onAudioChanged);
        btLink = new BtLink(this, (title, artist, album, totalMs) -> {
            CarAudio.btSetInfo(this, title, artist, album, totalMs);
            onAudioChanged();
        });
        btLink.start();
        CarAudio.link = btLink;
        BtLink.calls = new CallScreen(this, btLink);

        // Steering-wheel keys arrive as xy.android.nextmedia / previousmedia / playpause. The BT app ignores them
        // while it lacks audio focus (blinkService.hasAudioFocus), even though the phone is audible. If it has
        // not sent the command itself within 400 ms (seen in the log as "Tx=======M?"), send it directly.
        wheelReceiver = new android.content.BroadcastReceiver() {
            @Override public void onReceive(android.content.Context c, Intent i) {
                if (CarAudio.btTitle == null || CarAudio.radioOn) return;
                String a = i.getAction();
                int tx = "xy.android.nextmedia".equals(a) ? BtLink.TX_NEXT
                        : "xy.android.previousmedia".equals(a) ? BtLink.TX_PREVIOUS : BtLink.TX_PLAY_PAUSE;
                long at = SystemClock.elapsedRealtime();
                ui.postDelayed(() -> {
                    if (CarAudio.btTxAt < at) {
                        android.util.Log.i("SentraBT", "wheel " + a + " -> direct");
                        btLink.music(tx);
                        btAsk = 2; // refresh the title soon
                    }
                }, 400);
            }
        };
        android.content.IntentFilter wf = new android.content.IntentFilter("xy.android.nextmedia");
        wf.addAction("xy.android.previousmedia");
        wf.addAction("xy.android.playpause");
        registerReceiver(wheelReceiver, wf);
        registerReceiver(screenReceiver, new IntentFilter(Intent.ACTION_SCREEN_OFF));
    }

    @Override
    protected void onDestroy() {
        try { unregisterReceiver(companionArtReceiver); } catch (Exception ignored) { }
        try { unregisterReceiver(btReceiver); } catch (Exception ignored) { }
        try { unregisterReceiver(wheelReceiver); } catch (Exception ignored) { }
        try { unregisterReceiver(screenReceiver); } catch (Exception ignored) { }
        btLink.stop();
        if (CarAudio.link == btLink) CarAudio.link = null;
        BtLink.calls = null;
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemBars();
        startLocation();
        attachMedia();
        CarAudio.watchRadio(this::onAudioChanged);
        ui.post(tick);
    }

    private void onAudioChanged() {
        trackBluetoothSong();
        if (mTitle != null) renderMedia();
        updateSheet();
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(tick);
        if (lm != null) lm.removeUpdates(locListener);
        try { msm.removeOnActiveSessionsChangedListener(sessionsListener); } catch (Exception ignored) { }
        setController(null);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent.getBooleanExtra("keepSheet", false)) return; // coming back after opening the radio
        // module probe: adb shell am start ... --es btProbe "30" or "23|AABBCCDDEEFF" or "57|AABBCCDDEEFF|ATZ\r"
        String probe = intent.getStringExtra("btProbe");
        if (probe != null && btLink != null) {
            String[] p = probe.replace("\\r", "\r").replace("\\n", "\n").split("\\|", -1);
            btLink.raw(Integer.parseInt(p[0]), java.util.Arrays.copyOfRange(p, 1, p.length));
            return;
        }
        // OBD reader address for the head unit's own Bluetooth (never in the repo):
        // adb shell am start -n com.ebrah.sentra/.MainActivity --es obdAddr AABBCCDDEEFF
        String obdAddr = intent.getStringExtra("obdAddr");
        if (obdAddr != null) {
            ObdService.setBlinkAddress(this, obdAddr);
            return;
        }
        // look of the call screen without a real call (adb shell am start ... --es callPreview incoming|outgoing|talking)
        String preview = intent.getStringExtra("callPreview");
        if (preview != null && BtLink.calls != null) {
            String n = "6670000000";
            if (preview.equals("incoming")) BtLink.calls.onIncoming(n);
            else if (preview.equals("outgoing")) BtLink.calls.onOutgoing(n);
            else BtLink.calls.onTalking(n);
            ui.postDelayed(() -> { if (BtLink.calls != null) BtLink.calls.onHangUp(); }, 10_000);
            return;
        }
        showDrawer(false);
        hideSheet();
    }

    @Override
    public void onBackPressed() {
        showDrawer(false);
        hideSheet();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        startLocation();
        stopService(new Intent(this, TripService.class));
        TripService.start(this);
    }

    private void hideSystemBars() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            Theme want = resolveTheme();
            if (want != Theme.T) applyTheme(want);
            updateClock();
            updateProgress();
            updateFuel();
            // the module only answers song info when asked: ask every ~3 s (also after a launcher restart,
            // when play_status has not been repeated yet)
            if (!CarAudio.radioOn && --btAsk <= 0) { btAsk = 6; btLink.requestInfo(); }
            boolean fix = SystemClock.elapsedRealtime() - lastFixAt < 5000;
            gauge.setSpeed(fix ? lastSpeed : 0, fix, lastHeading);
            compass.setBearing(lastBearing, fix && bearingValid);
            if (src != Src.SESSION) renderMedia();
            updateSheet();
            updateEngineAlerts();
            updateMapExtras();
            ui.postDelayed(this, 500);
        }
    };

    // ───────────────────────────── theme ─────────────────────────────

    private SharedPreferences uiPrefs() { return getSharedPreferences("ui", MODE_PRIVATE); }

    private Theme resolveTheme() {
        int mode = uiPrefs().getInt("mode", MODE_AUTO);
        if (mode == MODE_DAY) return Theme.DAY;
        if (mode == MODE_NIGHT) return Theme.NIGHT;
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        return h >= 7 && h < 19 ? Theme.DAY : Theme.NIGHT;
    }

    private void cycleMode() {
        int mode = (uiPrefs().getInt("mode", MODE_AUTO) + 1) % 3;
        uiPrefs().edit().putInt("mode", mode).apply();
        Toast.makeText(this, mode == MODE_AUTO ? "Tema automático (día 7:00–19:00)"
                : mode == MODE_DAY ? "Tema día" : "Tema noche", Toast.LENGTH_SHORT).show();
        applyTheme(resolveTheme());
    }

    private int modeGlyphType() {
        int mode = uiPrefs().getInt("mode", MODE_AUTO);
        return mode == MODE_AUTO ? Glyph.AUTO_MODE : mode == MODE_DAY ? Glyph.SUN : Glyph.MOON;
    }

    private void applyTheme(Theme t) {
        Theme.T = t;
        setContentView(buildUi());
        renderMedia();
        updateFuel();
        updateClock();
        pushLocationToMap();
    }

    // ───────────────────────────── layout ─────────────────────────────

    private int px(float v) { return Math.round(v * k); }

    private View buildUi() {
        Theme t = Theme.T;
        FrameLayout root = new FrameLayout(this);
        root.addView(new BgView(this), match());

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(px(26), px(16), px(26), px(20));
        root.addView(content, match());

        content.addView(buildTopBar(), new LinearLayout.LayoutParams(-1, px(74)));

        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mainLp = new LinearLayout.LayoutParams(-1, 0, 1f);
        mainLp.topMargin = px(14);
        content.addView(main, mainLp);

        if (uiPrefs().getBoolean("mapExpanded", false)) {
            View hiddenGauge = buildGaugeCard(); hiddenGauge.setVisibility(View.GONE); main.addView(hiddenGauge);
            View hiddenMedia = buildMediaCard(); hiddenMedia.setVisibility(View.GONE); main.addView(hiddenMedia);
            main.addView(buildMapCard(), new LinearLayout.LayoutParams(0, -1, 0.72f));
            LinearLayout side = new LinearLayout(this); side.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams sideLp = new LinearLayout.LayoutParams(0, -1, 0.28f); sideLp.leftMargin = px(16); main.addView(side, sideLp);
            FrameLayout speedCard = card(); compactSpeed = text("-- km/h", 48, t.text, "sans-serif-medium"); compactSpeed.setGravity(Gravity.CENTER); speedCard.addView(compactSpeed, match()); side.addView(speedCard, new LinearLayout.LayoutParams(-1, 0, 0.42f));
            FrameLayout music = card(); LinearLayout col = new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL); col.setGravity(Gravity.CENTER); col.setPadding(px(10), px(8), px(10), px(8)); music.addView(col, match());
            compactArt = new ImageView(this); compactArt.setScaleType(ImageView.ScaleType.CENTER_CROP); col.addView(compactArt, new LinearLayout.LayoutParams(px(64), px(64)));
            compactTitle = text("Música", 18, t.text, "sans-serif-medium"); compactTitle.setMaxLines(2); compactTitle.setEllipsize(TextUtils.TruncateAt.END); compactTitle.setGravity(Gravity.CENTER); col.addView(compactTitle, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout controls = new LinearLayout(this); controls.setGravity(Gravity.CENTER); controls.addView(iconButton(Glyph.PLAY, px(27), v -> togglePlay()), new LinearLayout.LayoutParams(px(60), px(55))); controls.addView(iconButton(Glyph.NEXT, px(27), v -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)), new LinearLayout.LayoutParams(px(60), px(55))); col.addView(controls);
            LinearLayout.LayoutParams musicLp = new LinearLayout.LayoutParams(-1, 0, 0.58f); musicLp.topMargin = px(12); side.addView(music, musicLp);
        } else {
            compactSpeed = null; compactTitle = null; compactArt = null;
            main.addView(buildGaugeCard(), new LinearLayout.LayoutParams(px(330), -1));
            LinearLayout.LayoutParams mapLp = new LinearLayout.LayoutParams(px(400), -1); mapLp.leftMargin = px(16); main.addView(buildMapCard(), mapLp);
            LinearLayout.LayoutParams mediaLp = new LinearLayout.LayoutParams(0, -1, 1f); mediaLp.leftMargin = px(16); main.addView(buildMediaCard(), mediaLp);
        }

        LinearLayout.LayoutParams dockLp = new LinearLayout.LayoutParams(-1, px(148));
        dockLp.topMargin = px(18);
        content.addView(buildDock(), dockLp);

        root.addView(buildDrawer(), match());
        root.addView(buildSheet(), match());
        return root;
    }

    private View buildTopBar() {
        Theme t = Theme.T;
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        bar.addView(buildFuelChip(), new LinearLayout.LayoutParams(-2, px(64)));
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        clock = text("--:--", 56, t.text, t.day ? "sans-serif-light" : "sans-serif-thin");
        clock.setIncludeFontPadding(false);
        bar.addView(clock);

        LinearLayout dates = new LinearLayout(this);
        dates.setOrientation(LinearLayout.VERTICAL);
        dates.setPadding(px(16), 0, px(24), 0);
        day = text("", 19, t.text, "sans-serif-medium");
        date = text("", 15, t.muted, "sans-serif-medium");
        dates.addView(day);
        dates.addView(date);
        bar.addView(dates);

        View sep = new View(this);
        sep.setBackgroundColor(t.cardStroke);
        LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(px(1), px(44));
        sepLp.rightMargin = px(20);
        bar.addView(sep, sepLp);

        View mode = roundButton(modeGlyphType(), v -> cycleMode());
        modeGlyph = (Glyph) ((FrameLayout) mode).getChildAt(0);
        LinearLayout.LayoutParams modeLp = new LinearLayout.LayoutParams(px(58), px(58));
        modeLp.rightMargin = px(12);
        bar.addView(mode, modeLp);
        bar.addView(roundButton(Glyph.GEAR, v -> openSettings()),
                new LinearLayout.LayoutParams(px(58), px(58)));
        return bar;
    }

    // ───────────────────────────── fuel economy (km/l) ─────────────────────────────

    private View buildFuelChip() {
        Theme t = Theme.T;
        LinearLayout chip = new LinearLayout(this);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(px(10), 0, px(26), 0);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{t.card, t.cardBottom});
        bg.setCornerRadius(px(32));
        bg.setStroke(Math.max(1, px(1.2f)), t.cardStroke);
        chip.setBackground(bg);
        chip.setElevation(px(5));

        FrameLayout halo = new FrameLayout(this);
        GradientDrawable hb = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{t.accentLight, t.accent});
        hb.setShape(GradientDrawable.OVAL);
        halo.setBackground(hb);
        halo.addView(new Glyph(this, Glyph.FUEL, t.playFg),
                new FrameLayout.LayoutParams(px(24), px(24), Gravity.CENTER));
        chip.addView(halo, new LinearLayout.LayoutParams(px(46), px(46)));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(px(14), 0, 0, 0);
        fuelMain = text("-- km/l", 23, t.text, "sans-serif-medium");
        fuelMain.setIncludeFontPadding(false);
        fuelSub = text("", 13, t.muted, "sans-serif-medium");
        col.addView(fuelMain);
        col.addView(fuelSub);
        chip.addView(col);

        chip.setOnClickListener(v -> showFuelDialog());
        pressable(chip);
        return chip;
    }

    private void updateFuel() {
        // with the OBD reader live, show the engine's real consumption: now while moving, trip average when stopped
        ObdService.Data d = ObdService.last();
        if (d.connected && SystemClock.elapsedRealtime() - d.updatedAt < 45_000) {
            boolean hasTrip = d.tripKm >= 1f && d.tripLiters > 0.05f;
            float trip = hasTrip ? Math.min(d.tripKm / d.tripLiters, 99.9f) : -1;
            if (d.kmlNow > 0) {
                fuelMain.setText(String.format(es, "%.1f km/l", Math.min(d.kmlNow, 99.9f)));
                fuelSub.setText(hasTrip ? String.format(es, "Ahora · viaje %.1f", trip) : "Ahora (motor)");
            } else {
                fuelMain.setText(hasTrip ? String.format(es, "%.1f km/l", trip) : "-- km/l");
                fuelSub.setText(hasTrip ? String.format(es, "Viaje · %.0f km", d.tripKm)
                        : d.fuelRate >= 0 ? String.format(es, "Detenido · %.1f L/h", d.fuelRate) : "Motor conectado");
            }
            return;
        }
        SharedPreferences p = getSharedPreferences(TripService.PREFS, MODE_PRIVATE);
        float km = p.getFloat(TripService.KM, 0f);
        float kml = p.getFloat(TripService.LAST_KML, 0f);
        fuelMain.setText(kml > 0 ? String.format(es, "%.1f km/l", kml) : "-- km/l");
        if (!p.getBoolean(TripService.BASELINE, false)) {
            fuelSub.setText("Toca al llenar el tanque");
        } else if (kml > 0) {
            int range = Math.max(0, Math.round(TripService.TANK_LITERS * kml - km));
            fuelSub.setText(String.format(es, "%.0f km · quedan ~%d km", km, range));
        } else {
            fuelSub.setText(String.format(es, "%.0f km desde que llenaste", km));
        }
    }

    private void showFuelDialog() {
        Theme t = Theme.T;
        SharedPreferences p = getSharedPreferences(TripService.PREFS, MODE_PRIVATE);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(px(28), px(12), px(28), 0);

        form.addView(text("Litros que cargaste", 15, t.muted, "sans-serif"));
        EditText liters = new EditText(this);
        liters.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        liters.setHint("ej. 38.5");
        liters.setTextColor(t.text);
        liters.setTextSize(TypedValue.COMPLEX_UNIT_PX, 26 * k);
        form.addView(liters);

        TextView kmLabel = text("Km recorridos desde la última vez que llenaste (GPS; puedes corregirlo con el Trip del tablero)", 15, t.muted, "sans-serif");
        kmLabel.setPadding(0, px(14), 0, 0);
        form.addView(kmLabel);
        EditText km = new EditText(this);
        km.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        km.setText(String.format(Locale.US, "%.1f", p.getFloat(TripService.KM, 0f)));
        km.setTextColor(t.text);
        km.setTextSize(TypedValue.COMPLEX_UNIT_PX, 26 * k);
        form.addView(km);

        CheckBox full = new CheckBox(this);
        full.setText("Llené el tanque completo");
        full.setTextColor(t.text);
        full.setTextSize(TypedValue.COMPLEX_UNIT_PX, 18 * k);
        full.setChecked(true);
        full.setPadding(0, px(10), 0, px(10));
        form.addView(full);

        String hint = p.getBoolean(TripService.BASELINE, false) ? null
                : "Primera vez: llena el tanque y guarda. Desde ahí se miden los km y en la siguiente carga verás tus km/l.";
        AlertDialog.Builder b = new AlertDialog.Builder(this, t.day
                ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Carga de gasolina")
                .setView(form)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Guardar", (d, w) -> saveFuel(liters, km, full.isChecked()));
        if (hint != null) b.setMessage(hint);
        b.setNeutralButton("Reiniciar", (d, w) -> {
            p.edit().remove(TripService.KM).remove(TripService.LITERS).remove(TripService.LAST_KML)
                    .remove(TripService.BASELINE).remove(TripService.TOTAL_KM).remove(TripService.TOTAL_L).apply();
            updateFuel();
        });
        AlertDialog dlg = b.create();
        dlg.setOnDismissListener(d -> hideSystemBars());
        dlg.show();
    }

    private void saveFuel(EditText litersField, EditText kmField, boolean full) {
        float l, km;
        try {
            l = Float.parseFloat(litersField.getText().toString().replace(',', '.'));
            km = Float.parseFloat(kmField.getText().toString().replace(',', '.'));
        } catch (NumberFormatException e) {
            Toast.makeText(this, "Escribe los litros, por ejemplo 38.5", Toast.LENGTH_LONG).show();
            return;
        }
        SharedPreferences p = getSharedPreferences(TripService.PREFS, MODE_PRIVATE);
        SharedPreferences.Editor e = p.edit();
        float liters = p.getFloat(TripService.LITERS, 0f) + l;
        if (!full) {
            e.putFloat(TripService.LITERS, liters).putFloat(TripService.KM, km).apply();
            Toast.makeText(this, "Carga parcial guardada; se sumará al llenar el tanque", Toast.LENGTH_LONG).show();
        } else if (!p.getBoolean(TripService.BASELINE, false)) {
            e.putBoolean(TripService.BASELINE, true).putFloat(TripService.KM, 0f).putFloat(TripService.LITERS, 0f).apply();
            Toast.makeText(this, "Listo. En tu próxima carga verás tus km/l", Toast.LENGTH_LONG).show();
        } else if (km > 0 && liters > 0) {
            float kml = km / liters;
            e.putFloat(TripService.LAST_KML, kml)
                    .putFloat(TripService.TOTAL_KM, p.getFloat(TripService.TOTAL_KM, 0f) + km)
                    .putFloat(TripService.TOTAL_L, p.getFloat(TripService.TOTAL_L, 0f) + liters)
                    .putFloat(TripService.KM, 0f).putFloat(TripService.LITERS, 0f).apply();
            Toast.makeText(this, String.format(es, "Rendimiento de este tanque: %.1f km/l", kml), Toast.LENGTH_LONG).show();
        }
        updateFuel();
    }

    // ───────────────────────────── speed + compass ─────────────────────────────

    private View buildGaugeCard() {
        Theme t = Theme.T;
        FrameLayout card = card();
        gauge = new GaugeView(this);
        card.addView(gauge, match());
        TextView label = text("VELOCIDAD", 13, t.muted, "sans-serif-medium");
        label.setLetterSpacing(0.3f);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2);
        lp.leftMargin = px(22);
        lp.topMargin = px(20);
        card.addView(label, lp);

        compass = new CompassView(this);
        FrameLayout.LayoutParams cLp = new FrameLayout.LayoutParams(px(70), px(70), Gravity.TOP | Gravity.END);
        cLp.topMargin = px(14);
        cLp.rightMargin = px(14);
        card.addView(compass, cLp);
        return card;
    }

    // ───────────────────────────── map ─────────────────────────────

    private View buildMapCard() {
        Theme t = Theme.T;
        FrameLayout card = card();
        card.setClipToOutline(true);
        map = new MapTileView(this);
        map.setTraffic(getSharedPreferences("ui", MODE_PRIVATE).getBoolean("traffic", false));
        card.addView(map, match());
        View trafficButton = smallButton("Tráfico", v -> { boolean enabled = !getSharedPreferences("ui", MODE_PRIVATE).getBoolean("traffic", false); getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("traffic", enabled).apply(); map.setTraffic(enabled); ((TextView) v).setAlpha(enabled ? 1f : 0.6f); });
        trafficButton.setAlpha(getSharedPreferences("ui", MODE_PRIVATE).getBoolean("traffic", false) ? 1f : 0.6f);
        FrameLayout.LayoutParams trafficLp = new FrameLayout.LayoutParams(-2, px(40), Gravity.TOP | Gravity.CENTER_HORIZONTAL); trafficLp.topMargin = px(14); card.addView(trafficButton, trafficLp);
        LinearLayout navBand = new LinearLayout(this); navBand.setOrientation(LinearLayout.HORIZONTAL); navBand.setPadding(px(12), px(8), px(12), px(8)); navBand.setBackgroundColor(t.card); navBand.setOnClickListener(v -> openNavigation());
        ImageView navArrow = new ImageView(this); navBand.addView(navArrow, new LinearLayout.LayoutParams(px(60), px(60)));
        LinearLayout navText = new LinearLayout(this); navText.setOrientation(LinearLayout.VERTICAL); TextView navMain = text("", 20, t.text, "sans-serif-medium"); TextView navDetail = text("", 16, t.muted, "sans-serif-medium"); navText.addView(navMain); navText.addView(navDetail); navBand.addView(navText, new LinearLayout.LayoutParams(0, -2, 1));
        FrameLayout.LayoutParams navLp = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP); navLp.topMargin = px(62); navLp.rightMargin = px(65); card.addView(navBand, navLp);
        Runnable updateNav = new Runnable() { public void run() { if (!navBand.isAttachedToWindow()) return; CompanionServer.Nav n = CompanionServer.navigation(); navBand.setVisibility(n == null ? View.GONE : View.VISIBLE); if (n != null) { navMain.setText(n.title + (n.text.isEmpty() ? "" : "\n" + n.text)); navDetail.setText(n.subText + (n.eta.isEmpty() ? "" : "  " + n.eta)); navArrow.setImageBitmap(CompanionServer.navIcon()); } navBand.postDelayed(this, 1000); } }; navBand.post(updateNav);
        // navigation: Waze when there is internet, an offline maps app when there is not (no Android Auto)
        map.setOnClickListener(v -> toggleMapMode());

        boolean expanded = uiPrefs().getBoolean("mapExpanded", false);
        if (selectedPlace != null) map.destination(selectedPlace.lat, selectedPlace.lon);
        LinearLayout actions = new LinearLayout(this); actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.addView(pill(expanded ? "Reducir" : "Agrandar", v -> toggleMapMode()), new LinearLayout.LayoutParams(-2, -1));
        if (expanded) { actions.addView(pill("Buscar", v -> searchDialog()), new LinearLayout.LayoutParams(-2, -1)); actions.addView(pill("Avisos", v -> noticesDialog()), new LinearLayout.LayoutParams(-2, -1)); actions.addView(pill("Centrar", v -> map.centerCar()), new LinearLayout.LayoutParams(-2, -1)); }
        FrameLayout.LayoutParams actionLp = new FrameLayout.LayoutParams(-2, px(42), Gravity.BOTTOM | Gravity.RIGHT); actionLp.bottomMargin = px(55); actionLp.rightMargin = px(12); card.addView(actions, actionLp);
        noticePopup = text("", 18, t.text, "sans-serif-medium"); noticePopup.setPadding(px(12), px(8), px(12), px(8)); noticePopup.setBackgroundColor(t.card); noticePopup.setVisibility(View.GONE); FrameLayout.LayoutParams popupLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL); popupLp.topMargin = px(62); card.addView(noticePopup, popupLp);
        // top label
        TextView label = text("UBICACIÓN", 12, t.text, "sans-serif-medium");
        label.setLetterSpacing(0.3f);
        label.setPadding(px(14), px(6), px(14), px(6));
        GradientDrawable lb = new GradientDrawable();
        lb.setCornerRadius(px(14));
        lb.setColor((t.card & 0x00FFFFFF) | 0xE6000000);
        label.setBackground(lb);
        FrameLayout.LayoutParams lLp = new FrameLayout.LayoutParams(-2, -2);
        lLp.leftMargin = px(14);
        lLp.topMargin = px(14);
        card.addView(label, lLp);

        // zoom buttons
        LinearLayout zoom = new LinearLayout(this);
        zoom.setOrientation(LinearLayout.VERTICAL);
        zoom.addView(smallButton("+", v -> map.zoomBy(1)), new LinearLayout.LayoutParams(px(46), px(46)));
        View gap = new View(this);
        zoom.addView(gap, new LinearLayout.LayoutParams(1, px(8)));
        zoom.addView(smallButton("−", v -> map.zoomBy(-1)), new LinearLayout.LayoutParams(px(46), px(46)));
        FrameLayout.LayoutParams zLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        zLp.topMargin = px(14);
        zLp.rightMargin = px(14);
        card.addView(zoom, zLp);

        // address panel
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(px(18), px(12), px(18), px(14));
        GradientDrawable pb = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{(t.card & 0x00FFFFFF) | 0xEE000000, t.card});
        panel.setBackground(pb);
        mapStreet = text(street, 19, t.text, "sans-serif-medium");
        mapStreet.setSingleLine(true);
        mapStreet.setEllipsize(TextUtils.TruncateAt.END);
        mapArea = text(area, 14, t.muted, "sans-serif-medium");
        mapArea.setSingleLine(true);
        mapArea.setEllipsize(TextUtils.TruncateAt.END);
        panel.addView(mapStreet);
        panel.addView(mapArea);
        if (expanded) { mapInfo = text("", 16, t.text, "sans-serif-medium"); panel.removeAllViews(); panel.addView(mapInfo); } else mapInfo = null;
        card.addView(panel, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        return card;
    }

    private void toggleMapMode() {
        uiPrefs().edit().putBoolean("mapExpanded", !uiPrefs().getBoolean("mapExpanded", false)).apply();
        android.transition.TransitionManager.beginDelayedTransition((ViewGroup) getWindow().getDecorView(), new android.transition.AutoTransition().setDuration(220));
        View next = buildUi(); next.setAlpha(0f); setContentView(next); next.animate().alpha(1f).setDuration(220).start(); renderMedia(); updateFuel(); updateClock(); pushLocationToMap();
    }
    private void updateMapExtras() {
        if (compactSpeed != null) { boolean fix = SystemClock.elapsedRealtime() - lastFixAt < 5000; compactSpeed.setText(fix ? Math.round(lastSpeed) + " km/h" : "-- km/h"); compactTitle.setText(mTitle.getText()); compactArt.setImageDrawable(mArt.getDrawable()); }
        if (mapInfo != null) { ObdService.Data d = ObdService.last(); boolean fresh = d.connected && SystemClock.elapsedRealtime() - d.updatedAt < 45000; String fuel = fresh && d.kmlNow > 0 ? String.format(es, "%.1f km/l", Math.min(d.kmlNow, 99.9f)) : "-- km/l"; CompanionServer.Nav n = CompanionServer.navigation(); mapInfo.setText((SystemClock.elapsedRealtime() - lastFixAt < 5000 ? Math.round(lastSpeed) + " km/h" : "-- km/h") + "   ·   " + fuel + (n == null ? "" : "   ·   " + n.title + "  " + n.text + "  " + n.subText + "  " + n.eta)); }
        org.json.JSONObject place = CompanionServer.takePlace(); if (place != null) { if (place.has("lat") && place.has("lon")) { double la=place.optDouble("lat", 999), lo=place.optDouble("lon", 999); if (Math.abs(la)<=90 && Math.abs(lo)<=180) selectPlace(new PlaceSearch.Place(place.optString("name", "Lugar"), place.optString("text"), la, lo)); } else { String query=place.optString("text"); if (!query.isEmpty()) runSearch(query, true); } }
        List<org.json.JSONObject> notices = CompanionServer.notices(); if (!notices.isEmpty()) { org.json.JSONObject n=notices.get(notices.size()-1); long at=n.optLong("at"); if (at != seenNoticeAt) { seenNoticeAt=at; noticePopup.setText(n.optString("appName") + " · " + n.optString("title")); noticePopup.setVisibility(View.VISIBLE); TextView popup=noticePopup; popup.postDelayed(() -> popup.setVisibility(View.GONE), 5000); } }
    }
    private void searchDialog() {
        LinearLayout box = new LinearLayout(this); box.setPadding(px(20),px(10),px(20),px(10)); box.setOrientation(LinearLayout.VERTICAL);
        EditText input = new EditText(this); input.setSingleLine(); input.setTextSize(22); input.setHint("Buscar lugar"); box.addView(input);
        LinearLayout history = new LinearLayout(this); history.setOrientation(LinearLayout.VERTICAL); box.addView(history);
        try { org.json.JSONArray a=new org.json.JSONArray(uiPrefs().getString("searchHistory", "[]")); for (int i=0;i<a.length();i++) { String q=a.optString(i); TextView row=text(q,20,Theme.T.text,"sans-serif-medium"); row.setPadding(0,px(10),0,px(10)); row.setOnClickListener(v -> input.setText(q)); history.addView(row); } } catch (Exception ignored) {}
        new AlertDialog.Builder(this).setTitle("Buscar").setView(box).setNegativeButton("Cerrar", null).setPositiveButton("Buscar", (d,w) -> { String q=input.getText().toString().trim(); if (!q.isEmpty()) runSearch(q,false); }).show();
    }
    private void runSearch(String q, boolean shared) {
        if (!shared) { try { org.json.JSONArray old=new org.json.JSONArray(uiPrefs().getString("searchHistory", "[]")), next=new org.json.JSONArray(); next.put(q); for (int i=0;i<old.length() && next.length()<10;i++) if (!q.equalsIgnoreCase(old.optString(i))) next.put(old.optString(i)); uiPrefs().edit().putString("searchHistory",next.toString()).apply(); } catch (Exception ignored) {} }
        Toast.makeText(this,"Buscando…",Toast.LENGTH_SHORT).show(); double la=lat, lo=lon;
        bg.execute(() -> { try { List<PlaceSearch.Place> found=PlaceSearch.search(this,q,la,lo); ui.post(() -> { if (isFinishing()) return; if (found.isEmpty()) { Toast.makeText(this,"Sin resultados",Toast.LENGTH_LONG).show(); return; } if (shared) { selectPlace(found.get(0)); return; } String[] names=new String[found.size()]; for(int i=0;i<names.length;i++) names[i]=found.get(i).name + "\n" + found.get(i).address; new AlertDialog.Builder(this).setTitle("Resultados").setItems(names,(d,which)->selectPlace(found.get(which))).setNegativeButton("Cerrar",null).show(); }); } catch (Exception e) { ui.post(() -> Toast.makeText(this,"Sin internet: conecta el teléfono",Toast.LENGTH_LONG).show()); } });
    }
    private void selectPlace(PlaceSearch.Place p) {
        selectedPlace=p; if (map != null) map.destination(p.lat,p.lon); float[] distance=new float[1]; Location.distanceBetween(lat,lon,p.lat,p.lon,distance); String dist=SystemClock.elapsedRealtime()-lastFixAt<5000 ? String.format(es,"%.1f km en línea recta",distance[0]/1000f) : "Distancia no disponible";
        new AlertDialog.Builder(this).setTitle(p.name).setMessage(p.address + "\n" + dist).setPositiveButton("Navegar en el teléfono", (d,w) -> { try { CompanionServer.destination(new org.json.JSONObject().put("name",p.name).put("lat",p.lat).put("lon",p.lon).put("id",java.util.UUID.randomUUID().toString())); Toast.makeText(this,"Destino listo para el teléfono",Toast.LENGTH_SHORT).show(); } catch(Exception ignored) {} }).setNeutralButton("Abrir en Waze del estéreo", (d,w) -> { try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("waze://?ll="+p.lat+","+p.lon+"&navigate=yes")).setPackage("com.waze")); } catch (Exception e) { Toast.makeText(this,"Waze no está disponible",Toast.LENGTH_SHORT).show(); } }).setNegativeButton("Cerrar",null).show();
    }
    private void noticesDialog() { List<org.json.JSONObject> list=CompanionServer.notices(); String[] rows=new String[list.size()]; boolean moving=lastFixAt == 0 || SystemClock.elapsedRealtime()-lastFixAt>=5000 || lastSpeed>10; for(int i=0;i<rows.length;i++) { org.json.JSONObject n=list.get(rows.length-i-1); rows[i]=n.optString("appName") + " · " + n.optString("title") + (moving || n.optString("text").isEmpty() ? "" : "\n" + n.optString("text")); } AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Avisos").setItems(rows,(d,w)->{}).setNegativeButton("Cerrar",null).show(); if (!moving) { Runnable guard = new Runnable() { public void run() { if (!dialog.isShowing()) return; if (lastFixAt == 0 || SystemClock.elapsedRealtime()-lastFixAt>=5000 || lastSpeed>10) dialog.dismiss(); else ui.postDelayed(this, 500); } }; ui.postDelayed(guard, 500); } }

    private void pushLocationToMap() {
        if (map == null) return;
        boolean fix = SystemClock.elapsedRealtime() - lastFixAt < 5000;
        map.setLocation(lat, lon, lastBearing, bearingValid, fix);
        mapStreet.setText(street);
        mapArea.setText(area);
    }

    private void maybeGeocode(Location l) {
        long now = SystemClock.elapsedRealtime();
        if (!Geocoder.isPresent()) return;
        if (lastGeocoded != null && (now - lastGeocodeAt < 15000 || l.distanceTo(lastGeocoded) < 120)) return;
        lastGeocoded = l;
        lastGeocodeAt = now;
        final double la = l.getLatitude(), lo = l.getLongitude();
        bg.execute(() -> {
            try {
                List<Address> res = new Geocoder(this, es).getFromLocation(la, lo, 1);
                if (res == null || res.isEmpty()) return;
                Address a = res.get(0);
                String s = a.getThoroughfare();
                if (s != null && a.getSubThoroughfare() != null) s = s + " " + a.getSubThoroughfare();
                String col = a.getSubLocality();
                String city = a.getLocality() != null ? a.getLocality() : "Culiacán";
                final String st = s != null ? s : city;
                final String ar = col != null ? col + " · " + city : city + ", " + (a.getAdminArea() != null ? a.getAdminArea() : "Sinaloa");
                ui.post(() -> { street = st; area = ar; if (mapStreet != null) { mapStreet.setText(st); mapArea.setText(ar); } });
            } catch (Exception ignored) { }
        });
    }

    // ───────────────────────────── media ─────────────────────────────

    private View buildMediaCard() {
        Theme t = Theme.T;
        FrameLayout card = card();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(px(24), px(22), px(24), px(18));
        card.addView(col, match());

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        col.addView(head);

        FrameLayout artFrame = new FrameLayout(this);
        GradientDrawable artBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{t.artTop, t.artBottom});
        artBg.setCornerRadius(px(18));
        artFrame.setBackground(artBg);
        artFrame.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), px(18));
            }
        });
        artFrame.setClipToOutline(true);
        artFrame.setElevation(px(8));
        artFrame.addView(new Glyph(this, Glyph.MUSIC, t.day ? 0xCC6E5020 : 0xCCEAD2A0),
                new FrameLayout.LayoutParams(px(54), px(54), Gravity.CENTER));
        mArt = new ImageView(this);
        mArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mArt.setVisibility(View.GONE);
        artFrame.addView(mArt, match());
        artFrame.setOnClickListener(v -> openMediaApp());
        pressable(artFrame);
        head.addView(artFrame, new LinearLayout.LayoutParams(px(124), px(124)));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(0, -2, 1f);
        infoLp.leftMargin = px(20);
        head.addView(info, infoLp);

        mSource = text("", 12, t.accent, "sans-serif-medium");
        mSource.setLetterSpacing(0.22f);
        mSource.setSingleLine(true);
        mSource.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(mSource);
        mTitle = text("", 25, t.text, "sans-serif-medium");
        mTitle.setMaxLines(2);
        mTitle.setEllipsize(TextUtils.TruncateAt.END);
        mTitle.setPadding(0, px(6), 0, px(2));
        info.addView(mTitle);
        mArtist = text("", 17, t.muted, "sans-serif-medium");
        mArtist.setSingleLine(true);
        mArtist.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(mArtist);

        col.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1f));

        // audio source shortcuts
        LinearLayout sources = new LinearLayout(this);
        sources.setGravity(Gravity.CENTER_VERTICAL);
        sources.addView(sourceChip("Bluetooth", Glyph.PHONE, v -> showSheet("bt")), chipLp(false));
        sources.addView(sourceChip("Radio FM", Glyph.RADIO, v -> showSheet("radio")), chipLp(true));
        sources.addView(sourceChip("USB", Glyph.MUSIC, v -> showSheet("usb")), chipLp(true));
        col.addView(sources, new LinearLayout.LayoutParams(-1, px(44)));
        col.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1f));

        mBar = new BarView(this);
        col.addView(mBar, new LinearLayout.LayoutParams(-1, px(5)));
        LinearLayout times = new LinearLayout(this);
        times.setPadding(0, px(6), 0, 0);
        mElapsed = text("0:00", 13, t.muted, "sans-serif-medium");
        mDuration = text("0:00", 13, t.muted, "sans-serif-medium");
        times.addView(mElapsed);
        times.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        times.addView(mDuration);
        col.addView(times);

        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER);
        controls.setPadding(0, px(4), 0, 0);
        controls.addView(iconButton(Glyph.PREV, px(30), v -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)),
                new LinearLayout.LayoutParams(px(76), px(76)));
        FrameLayout play = new FrameLayout(this);
        GradientDrawable playBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{t.accentLight, t.accent, t.accentDeep});
        playBg.setShape(GradientDrawable.OVAL);
        play.setBackground(playBg);
        play.setElevation(px(10));
        mPlayGlyph = new Glyph(this, Glyph.PLAY, t.playFg);
        play.addView(mPlayGlyph, new FrameLayout.LayoutParams(px(32), px(32), Gravity.CENTER));
        play.setOnClickListener(v -> togglePlay());
        pressable(play);
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(px(84), px(84));
        playLp.leftMargin = px(30);
        playLp.rightMargin = px(30);
        controls.addView(play, playLp);
        controls.addView(iconButton(Glyph.NEXT, px(30), v -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)),
                new LinearLayout.LayoutParams(px(76), px(76)));
        col.addView(controls, new LinearLayout.LayoutParams(-1, -2));
        return card;
    }

    private LinearLayout.LayoutParams chipLp(boolean gap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
        if (gap) lp.leftMargin = px(10);
        return lp;
    }

    private View sourceChip(String label, int glyph, View.OnClickListener onTap) {
        Theme t = Theme.T;
        LinearLayout c = new LinearLayout(this);
        c.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(px(22));
        bg.setColor(t.halo);
        bg.setStroke(Math.max(1, px(1)), (t.accent & 0x00FFFFFF) | 0x55000000);
        c.setBackground(bg);
        c.addView(new Glyph(this, glyph, t.glyph), new LinearLayout.LayoutParams(px(18), px(18)));
        TextView tv = text(label, 15, t.text, "sans-serif-medium");
        tv.setPadding(px(8), 0, 0, 0);
        tv.setSingleLine(true);
        c.addView(tv);
        c.setOnClickListener(onTap);
        pressable(c);
        return c;
    }

    // ───────────────────────────── mini widgets: Bluetooth / Radio / USB ─────────────────────────────

    private View buildSheet() {
        sheet = new FrameLayout(this);
        sheet.setBackgroundColor(Theme.T.day ? 0x80000000 : 0xB0000000);
        sheet.setVisibility(View.GONE);
        sheet.setOnClickListener(v -> hideSheet()); // tap outside closes
        sheetCard = card();
        sheetCard.setClickable(true);
        sheetCard.setElevation(px(24));
        sheet.addView(sheetCard, new FrameLayout.LayoutParams(px(860), px(560), Gravity.CENTER));
        return sheet;
    }

    private void showSheet(String kind) {
        sheetKind = kind;
        sheetCard.removeAllViews();
        sFreq = sSub = sTitle = sArtist = null;
        sPlay = null;
        sArt = null;
        sScale = null;
        mVal = mUnit = null;
        mTrip = mCodes = null;
        View content = kind.equals("radio") ? radioSheet() : kind.equals("usb") ? usbSheet()
                : kind.equals("motor") ? motorSheet() : kind.equals("diagnostico") ? diagnosticSheet() : btSheet();
        sheetCard.addView(content, match());
        sheet.setAlpha(0f);
        sheetCard.setScaleX(0.94f);
        sheetCard.setScaleY(0.94f);
        sheet.setVisibility(View.VISIBLE);
        updateSheet();
        sheet.animate().alpha(1f).setDuration(180).start();
        sheetCard.animate().scaleX(1f).scaleY(1f).setDuration(220).start();
    }

    private void hideSheet() {
        if (sheet == null || sheet.getVisibility() != View.VISIBLE) return;
        sheetKind = "";
        sheet.animate().alpha(0f).setDuration(150).withEndAction(() -> sheet.setVisibility(View.GONE)).start();
    }

    private LinearLayout sheetFrame(int glyph, String title, String subtitle) {
        Theme t = Theme.T;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(px(34), px(28), px(34), px(28));
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout halo = new FrameLayout(this);
        GradientDrawable hb = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{t.accentLight, t.accent});
        hb.setShape(GradientDrawable.OVAL);
        halo.setBackground(hb);
        halo.addView(new Glyph(this, glyph, t.playFg), new FrameLayout.LayoutParams(px(28), px(28), Gravity.CENTER));
        head.addView(halo, new LinearLayout.LayoutParams(px(56), px(56)));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(px(18), 0, 0, 0);
        titles.addView(text(title, 28, t.text, "serif"));
        sSub = text(subtitle, 15, t.muted, "sans-serif-medium");
        titles.addView(sSub);
        head.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));
        head.addView(roundButton(Glyph.CLOSE, v -> hideSheet()), new LinearLayout.LayoutParams(px(58), px(58)));
        col.addView(head);
        return col;
    }

    private View controlRow(View.OnClickListener prev, View.OnClickListener play, View.OnClickListener next, int big) {
        Theme t = Theme.T;
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        row.addView(iconButton(Glyph.PREV, px(34), prev), new LinearLayout.LayoutParams(px(90), px(90)));
        FrameLayout p = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{t.accentLight, t.accent, t.accentDeep});
        bg.setShape(GradientDrawable.OVAL);
        p.setBackground(bg);
        p.setElevation(px(10));
        sPlay = new Glyph(this, Glyph.PLAY, t.playFg);
        p.addView(sPlay, new FrameLayout.LayoutParams(px(38), px(38), Gravity.CENTER));
        p.setOnClickListener(play);
        pressable(p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(big), px(big));
        lp.leftMargin = px(44);
        lp.rightMargin = px(44);
        row.addView(p, lp);
        row.addView(iconButton(Glyph.NEXT, px(34), next), new LinearLayout.LayoutParams(px(90), px(90)));
        return row;
    }

    private View pill(String label, View.OnClickListener l) {
        Theme t = Theme.T;
        TextView b = text(label, 17, t.text, "sans-serif-medium");
        b.setGravity(Gravity.CENTER);
        b.setPadding(px(22), 0, px(22), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(px(26));
        bg.setColor(t.halo);
        bg.setStroke(Math.max(1, px(1)), (t.accent & 0x00FFFFFF) | 0x66000000);
        b.setBackground(bg);
        b.setOnClickListener(l);
        pressable(b);
        return b;
    }

    private View btSheet() {
        Theme t = Theme.T;
        LinearLayout col = sheetFrame(Glyph.PHONE, "Bluetooth", "");
        col.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1f));
        LinearLayout song = new LinearLayout(this);
        song.setGravity(Gravity.CENTER_VERTICAL);
        sArt = new ImageView(this);
        sArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        sArt.setVisibility(View.GONE);
        LinearLayout.LayoutParams artLp = new LinearLayout.LayoutParams(px(104), px(104));
        artLp.rightMargin = px(18);
        song.addView(sArt, artLp);
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        song.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));
        col.addView(song, new LinearLayout.LayoutParams(-1, -2));
        sTitle = text("", 34, t.text, "sans-serif-medium");
        sTitle.setGravity(Gravity.CENTER);
        sTitle.setMaxLines(2);
        sTitle.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(sTitle, new LinearLayout.LayoutParams(-1, -2));
        sArtist = text("", 19, t.muted, "sans-serif-medium");
        sArtist.setGravity(Gravity.CENTER);
        sArtist.setSingleLine(true);
        sArtist.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(sArtist, new LinearLayout.LayoutParams(-1, -2));
        col.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1f));
        col.addView(controlRow(v -> CarAudio.btPrev(this), v -> {
            if (CarAudio.btPlaying) CarAudio.btPause(this); else { CarAudio.btPlay(this); CarAudio.radioOn = false; PlayerService.stop(); }
            CarAudio.btPlaying = !CarAudio.btPlaying;
            onAudioChanged();
        }, v -> CarAudio.btNext(this), 104));
        col.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1f));
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER);
        actions.addView(pill("Llamadas y contactos", v -> { hideSheet(); launch(BT_APP); }), new LinearLayout.LayoutParams(-2, px(52)));
        col.addView(actions);
        return col;
    }

    private View radioSheet() {
        Theme t = Theme.T;
        LinearLayout col = sheetFrame(Glyph.RADIO, "Radio FM", "");
        col.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1f));
        LinearLayout freqRow = new LinearLayout(this);
        freqRow.setGravity(Gravity.CENTER | Gravity.BOTTOM);
        sFreq = text("--.-", 104, t.text, t.day ? "sans-serif-light" : "sans-serif-thin");
        sFreq.setIncludeFontPadding(false);
        freqRow.addView(sFreq);
        TextView mhz = text("  MHz", 24, t.accent, "sans-serif-medium");
        mhz.setPadding(0, 0, 0, px(14));
        freqRow.addView(mhz);
        col.addView(freqRow, new LinearLayout.LayoutParams(-1, -2));
        sScale = new BarView(this);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(-1, px(6));
        sLp.topMargin = px(14);
        sLp.leftMargin = px(60);
        sLp.rightMargin = px(60);
        col.addView(sScale, sLp);
        LinearLayout ends = new LinearLayout(this);
        ends.setPadding(px(60), px(6), px(60), 0);
        ends.addView(text("87.5", 13, t.muted, "sans-serif-medium"));
        ends.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        ends.addView(text("108.0", 13, t.muted, "sans-serif-medium"));
        col.addView(ends);
        col.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1f));
        col.addView(controlRow(v -> CarAudio.radioPrevStation(this), v -> {
            if (CarAudio.radioOn) CarAudio.radioStop(this); else CarAudio.radioStart(this);
            onAudioChanged();
        }, v -> CarAudio.radioNextStation(this), 104));
        col.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1f));
        LinearLayout fine = new LinearLayout(this);
        fine.setGravity(Gravity.CENTER);
        fine.addView(pill("−  0.05", v -> CarAudio.radioStepDown(this)), new LinearLayout.LayoutParams(px(150), px(52)));
        View gap = new View(this);
        fine.addView(gap, new LinearLayout.LayoutParams(px(20), 1));
        fine.addView(pill("+  0.05", v -> CarAudio.radioStepUp(this)), new LinearLayout.LayoutParams(px(150), px(52)));
        col.addView(fine);
        return col;
    }

    private View usbSheet() {
        Theme t = Theme.T;
        LinearLayout col = sheetFrame(Glyph.MUSIC, "Música USB", "");
        List<PlayerService.Song> songs = checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED ? PlayerService.scan(this) : new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, 2);
        }
        sSub.setText(songs.isEmpty() ? "" : songs.size() + " canciones");
        if (songs.isEmpty()) {
            TextView empty = text("No encontré canciones.\nConecta una memoria USB con música (MP3, FLAC, M4A).",
                    20, t.muted, "sans-serif-medium");
            empty.setGravity(Gravity.CENTER);
            col.addView(empty, new LinearLayout.LayoutParams(-1, 0, 1f));
            return col;
        }
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, px(14), 0, px(6));
        PlayerService.Song cur = PlayerService.current();
        for (int i = 0; i < songs.size(); i++) {
            PlayerService.Song s = songs.get(i);
            boolean now = cur != null && cur.id == s.id;
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(px(16), 0, px(16), 0);
            GradientDrawable rb = new GradientDrawable();
            rb.setCornerRadius(px(16));
            rb.setColor(now ? t.halo : 0x00000000);
            row.setBackground(rb);
            TextView num = text(String.valueOf(i + 1), 15, now ? t.accent : t.muted, "sans-serif-medium");
            row.addView(num, new LinearLayout.LayoutParams(px(44), -2));
            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            TextView ti = text(s.title, 19, now ? t.accent : t.text, "sans-serif-medium");
            ti.setSingleLine(true);
            ti.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(ti);
            if (!s.artist.isEmpty()) {
                TextView ar = text(s.artist, 14, t.muted, "sans-serif-medium");
                ar.setSingleLine(true);
                info.addView(ar);
            }
            row.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));
            row.addView(text(s.duration > 0 ? fmt(s.duration) : "", 14, t.muted, "sans-serif-medium"));
            final int idx = i;
            row.setOnClickListener(v -> {
                CarAudio.radioStop(this);
                CarAudio.btPause(this);
                CarAudio.btPlaying = false;
                PlayerService.playQueue(this, songs, idx);
                hideSheet();
            });
            pressable(row);
            list.addView(row, new LinearLayout.LayoutParams(-1, px(68)));
        }
        sv.addView(list);
        col.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        return col;
    }

    private void updateSheet() {
        if (sheet == null || sheet.getVisibility() != View.VISIBLE) return;
        if (sheetKind.equals("motor")) { updateMotor(); return; }
        if (sheetKind.equals("radio")) {
            if (sFreq != null) sFreq.setText(CarAudio.radioFreq > 0 ? freqText() : "--.-");
            if (sScale != null) sScale.setFraction(CarAudio.radioFreq > 0 ? (CarAudio.radioFreq - 87500) / 20500f : 0f);
            if (sPlay != null) sPlay.setType(CarAudio.radioOn ? Glyph.PAUSE : Glyph.PLAY);
            if (sSub != null) sSub.setText(CarAudio.radioOn ? "Encendida · ⏮ ⏭ estaciones guardadas" : "Toca ▶ para encender");
        } else if (sheetKind.equals("bt")) {
            boolean has = CarAudio.btTitle != null;
            showArtwork(sArt, bluetoothArtwork());
            if (sTitle != null) sTitle.setText(has ? (CarAudio.btTitle.isEmpty() ? "Música del teléfono" : CarAudio.btTitle) : "Pon música en tu teléfono");
            if (sArtist != null) sArtist.setText(has ? (CarAudio.btArtist == null ? "" : CarAudio.btArtist)
                    : "Spotify, YouTube Music o cualquier app, conectado por Bluetooth al carro");
            if (sPlay != null) sPlay.setType(CarAudio.btPlaying ? Glyph.PAUSE : Glyph.PLAY);
            if (sSub != null) sSub.setText(has ? (CarAudio.btPlaying ? "Sonando desde tu teléfono" : "En pausa") : "Esperando música del teléfono");
        }
    }

    // ───────────────────────────── engine (OBD-II) ─────────────────────────────

    private static final String[] M_LABELS = { "RPM", "Temperatura del motor", "Batería", "Rendimiento ahora",
            "Consumo", "Carga del motor", "Acelerador", "Gasolina" };

    /** Scroll area that shows there is more below: always-visible bar, faded bottom edge, room at the end. */
    private ScrollView sheetScroll(LinearLayout col) {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(true);
        sv.setScrollbarFadingEnabled(false);
        sv.setVerticalFadingEdgeEnabled(true);
        sv.setFadingEdgeLength(px(48));
        col.setPadding(col.getPaddingLeft(), col.getPaddingTop(), px(10), px(28));
        sv.addView(col);
        return sv;
    }

    private View motorSheet() {
        Theme t = Theme.T;
        LinearLayout frame = sheetFrame(Glyph.ENGINE, "Motor", "");
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        frame.addView(sheetScroll(col), new LinearLayout.LayoutParams(-1, 0, 1f));
        mVal = new TextView[M_LABELS.length];
        mUnit = new TextView[M_LABELS.length];
        for (int row = 0; row < 2; row++) {
            LinearLayout r = new LinearLayout(this);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, px(100));
            rlp.topMargin = px(14);
            for (int c = 0; c < 4; c++) {
                int i = row * 4 + c;
                LinearLayout cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER);
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(px(18));
                bg.setColor(t.halo);
                cell.setBackground(bg);
                LinearLayout num = new LinearLayout(this);
                num.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
                mVal[i] = text("--", 44, t.text, t.day ? "sans-serif-light" : "sans-serif-thin");
                mVal[i].setIncludeFontPadding(false);
                mUnit[i] = text("", 17, t.accent, "sans-serif-medium");
                mUnit[i].setPadding(px(6), 0, 0, px(6));
                num.addView(mVal[i]);
                num.addView(mUnit[i]);
                cell.addView(num);
                TextView label = text(M_LABELS[i], 14, t.muted, "sans-serif-medium");
                label.setGravity(Gravity.CENTER);
                cell.addView(label);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -1, 1f);
                clp.leftMargin = px(6);
                clp.rightMargin = px(6);
                r.addView(cell, clp);
            }
            col.addView(r, rlp);
        }
        mTrip = text("", 17, t.text, "sans-serif-medium");
        mTrip.setPadding(px(6), px(16), 0, 0);
        col.addView(mTrip);
        mCodes = text("", 16, t.muted, "sans-serif-medium");
        mCodes.setPadding(px(6), px(4), 0, px(12));
        col.addView(mCodes);
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER);
        actions.addView(pill("Borrar códigos", v -> confirmClearCodes()), new LinearLayout.LayoutParams(-2, px(52)));
        actions.addView(new View(this), new LinearLayout.LayoutParams(px(16), 1));
        actions.addView(pill("Buscar lector otra vez", v -> {
            ObdService.rescan(this);
            Toast.makeText(this, "Buscando el lector OBD…", Toast.LENGTH_SHORT).show();
        }), new LinearLayout.LayoutParams(-2, px(52)));
        actions.addView(new View(this), new LinearLayout.LayoutParams(px(16), 1));
        actions.addView(pill("Escanear todo", v -> { showSheet("diagnostico"); startDiagnostic(false, -2); }), new LinearLayout.LayoutParams(-2, px(52)));
        col.addView(actions);
        addServiceSection(col);
        return frame;
    }

    private LinearLayout diagnosticContent;
    private String diagnosticProgress = "Último informe guardado";
    private boolean diagnosticBusy;

    private View diagnosticSheet() {
        LinearLayout frame = sheetFrame(Glyph.ENGINE, "Diagnóstico", "");
        diagnosticContent = new LinearLayout(this);
        diagnosticContent.setOrientation(LinearLayout.VERTICAL);
        frame.addView(sheetScroll(diagnosticContent), new LinearLayout.LayoutParams(-1, 0, 1f));
        renderDiagnostic(CarScan.load(this));
        return frame;
    }

    private void startDiagnostic(boolean discover, int clearId) {
        if (diagnosticBusy) return;
        diagnosticBusy = true;
        diagnosticProgress = "Preparando diagnóstico…";
        renderDiagnostic(CarScan.load(this));
        boolean accepted = CarScan.start(this, discover, clearId, (progress, report) -> {
            diagnosticProgress = progress;
            if (progress.equals("Informe actualizado") || progress.startsWith("Error:")) diagnosticBusy = false;
            if (sheetKind.equals("diagnostico")) renderDiagnostic(report);
            updateEngineAlerts();
        });
        if (!accepted) {
            diagnosticBusy = false;
            diagnosticProgress = "Conecta el lector OBD antes de escanear";
            renderDiagnostic(CarScan.load(this));
        }
    }

    private void renderDiagnostic(CarScan.Report report) {
        if (diagnosticContent == null || !sheetKind.equals("diagnostico")) return;
        LinearLayout col = diagnosticContent;
        col.removeAllViews();
        Theme t = Theme.T;
        TextView status = text(diagnosticProgress, 18, t.accent, "sans-serif-medium");
        status.setPadding(0, px(14), 0, px(10)); col.addView(status);
        LinearLayout actions = new LinearLayout(this);
        View scan = pill("Escanear", v -> startDiagnostic(false, -2)); scan.setEnabled(!diagnosticBusy); actions.addView(scan);
        actions.addView(new View(this), new LinearLayout.LayoutParams(px(12), 1));
        View search = pill("Buscar módulos otra vez", v -> startDiagnostic(true, -2)); search.setEnabled(!diagnosticBusy); actions.addView(search);
        actions.addView(new View(this), new LinearLayout.LayoutParams(px(12), 1));
        View clear = pill("Borrar todos", v -> confirmDiagnosticClear(-1, "todos los módulos")); clear.setEnabled(!diagnosticBusy && report != null && !report.modules.isEmpty()); actions.addView(clear);
        col.addView(actions);
        if (report == null) { col.addView(text("Todavía no hay un informe guardado.", 18, t.muted, "sans-serif")); return; }
        TextView date = text("Informe: " + java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(report.date)), 16, t.muted, "sans-serif");
        date.setPadding(0, px(16), 0, px(8)); col.addView(date);
        int silent = 0; boolean engine = false;
        for (CarScan.Module module : report.modules) { if (!module.answered) silent++; else if (module.id == 0x7e0) engine = true; }
        if (!engine) {
            TextView hint = text("El motor no contestó: pon la llave en ON (o arranca) para escanear motor, transmisión y ABS.", 17, t.warn, "sans-serif-medium");
            hint.setPadding(0, 0, 0, px(8)); col.addView(hint);
        }
        for (CarScan.Module module : report.modules) {
            if (!module.answered) continue;
            String summary = !module.answered ? "no contestó" : !module.note.isEmpty() && module.codes.isEmpty() ? "lectura incompleta" : module.codes.isEmpty() ? "✔ sin códigos" : "⚠ " + module.codes.size() + (module.codes.size() == 1 ? " código" : " códigos");
            TextView row = text(module.name() + " · " + summary, 20, module.codes.isEmpty() ? t.text : t.warn, "sans-serif-medium");
            row.setPadding(px(12), px(14), px(12), px(14)); row.setBackgroundColor(t.halo);
            row.setOnClickListener(v -> showDiagnosticModule(module));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.bottomMargin = px(5); col.addView(row, lp);
        }
        if (silent > 0) col.addView(text(silent + " direcciones sin módulo o apagadas", 15, t.muted, "sans-serif"));
        TextView heading = text("Motor · monitores de preparación", 22, t.text, "serif"); heading.setPadding(0, px(18), 0, px(5)); col.addView(heading);
        col.addView(text(report.monitors, 17, t.text, "sans-serif"));
        TextView freeze = text("Cuadro congelado", 22, t.text, "serif"); freeze.setPadding(0, px(18), 0, px(5)); col.addView(freeze);
        col.addView(text(report.freeze, 17, t.text, "sans-serif"));
    }

    private void showDiagnosticModule(CarScan.Module module) {
        StringBuilder body = new StringBuilder();
        for (String code : module.codes) body.append(code).append("\n\n");
        if (module.codes.isEmpty()) body.append(module.answered && module.note.isEmpty() ? "Sin códigos." : "No hay códigos confirmados.");
        if (!module.note.isEmpty()) body.append("\n").append(module.note);
        AlertDialog dialog = serviceDialog().setTitle(module.name()).setMessage(body.toString())
                .setPositiveButton("Borrar códigos de este módulo", (d, w) -> confirmDiagnosticClear(module.id, module.name())).create();
        dialog.setOnDismissListener(d -> hideSystemBars()); dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!diagnosticBusy && module.answered);
    }

    private void confirmDiagnosticClear(int id, String name) {
        AlertDialog dialog = serviceDialog().setTitle("¿Borrar códigos de " + name + "?")
                .setMessage("Hazlo con el motor apagado y la llave en ON. Se volverán a leer los códigos; si la falla continúa pueden regresar.")
                .setPositiveButton("Borrar", (d, w) -> startDiagnostic(false, id)).create();
        dialog.setOnDismissListener(d -> hideSystemBars()); dialog.show();
    }

    private void addServiceSection(LinearLayout col) {
        Theme t = Theme.T;
        TextView heading = text("Servicio", 25, t.text, "serif");
        heading.setPadding(0, px(22), 0, px(8));
        col.addView(heading);

        LinearLayout odometer = new LinearLayout(this);
        odometer.setGravity(Gravity.CENTER_VERTICAL);
        serviceOdometer = text("", 19, t.text, "sans-serif-medium");
        odometer.addView(serviceOdometer, new LinearLayout.LayoutParams(0, -2, 1f));
        odometer.addView(pill("Corregir", v -> editOdometer()), new LinearLayout.LayoutParams(-2, px(48)));
        col.addView(odometer);
        for (int i = 0; i < serviceRows.length; i++) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            serviceStates[i] = text("", 19, t.text, "sans-serif-medium");
            serviceDetails[i] = text("", 16, t.muted, "sans-serif-medium");
            info.addView(serviceStates[i]);
            info.addView(serviceDetails[i]);
            row.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));
            final int index = i;
            row.addView(pill("Hecho", v -> {
                List<Maintenance.Item> items = Maintenance.status(this);
                if (index < items.size()) confirmService(items.get(index));
            }), new LinearLayout.LayoutParams(-2, px(48)));
            col.addView(row, new LinearLayout.LayoutParams(-1, px(64)));
            serviceRows[i] = row;
        }
    }

    private void updateServiceSection() {
        double km = Maintenance.estimatedKm(this);
        serviceOdometer.setText(Double.isNaN(km) ? "Escribe el kilometraje del tablero"
                : String.format(es, "Kilometraje estimado: %,d km", Math.round(km)));
        List<Maintenance.Item> items = Maintenance.status(this);
        Theme t = Theme.T;
        for (int i = 0; i < serviceRows.length; i++) {
            serviceRows[i].setVisibility(i < items.size() ? View.VISIBLE : View.GONE);
            if (i >= items.size()) continue;
            Maintenance.Item item = items.get(i);
            serviceStates[i].setText(item.name + " · " + item.state.label);
            serviceStates[i].setTextColor(item.state == Maintenance.State.DUE ? t.warn
                    : item.state == Maintenance.State.SOON ? t.accent : t.ok);
            serviceDetails[i].setText(serviceDetail(item));
        }
    }

    private String serviceDetail(Maintenance.Item item) {
        long day = 24 * 60 * 60_000L;
        long km = (long) Math.ceil(Math.abs(item.kmLeft));
        long days = (long) Math.ceil(Math.abs(item.timeLeft / (double) day));
        if (item.timeLeft <= 0 && item.kmLeft <= 0) {
            return String.format(es, "Vencido hace %,d km / %,d días", km, days);
        }
        if (item.timeLeft <= 0) return String.format(es, "Vencido hace %,d días", days);
        if (item.kmLeft <= 0) return String.format(es, "Vencido hace %,d km", km);
        return item.timeLeft == Long.MAX_VALUE ? String.format(es, "Faltan %,d km", km)
                : String.format(es, "Faltan %,d km o %,d días", km, days);
    }

    private AlertDialog.Builder serviceDialog() {
        return new AlertDialog.Builder(this, Theme.T.day
                ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert)
                .setNegativeButton("Cancelar", null);
    }

    private void editOdometer() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(px(28), px(12), px(28), 0);
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setSingleLine(true);
        input.setHint("Kilómetros");
        form.addView(input);
        AlertDialog dialog = serviceDialog().setTitle("Kilometraje del tablero").setView(form)
                .setPositiveButton("Guardar", null).create();
        dialog.setOnDismissListener(d -> hideSystemBars());
        input.requestFocus();
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            float km;
            try {
                km = Float.parseFloat(input.getText().toString().trim());
                if (!Float.isFinite(km) || km < 0) throw new NumberFormatException();
            } catch (NumberFormatException e) {
                input.setError("Escribe un kilometraje válido");
                return;
            }
            Maintenance.setOdometer(this, km);
            dialog.dismiss();
            updateMotor();
            updateEngineAlerts();
        });
    }

    private void confirmService(Maintenance.Item item) {
        AlertDialog dialog = serviceDialog().setTitle("¿Registrar el servicio?")
                .setMessage(item.name + " · Hoy")
                .setPositiveButton("Hecho", (d, w) -> {
                    Maintenance.markDone(this, item);
                    updateMotor();
                    updateEngineAlerts();
                }).create();
        dialog.setOnDismissListener(d -> hideSystemBars());
        dialog.show();
    }

    private void updateMotor() {
        if (mVal == null) return;
        updateServiceSection();
        Theme t = Theme.T;
        ObdService.Data d = ObdService.last();
        boolean fresh = d.connected && SystemClock.elapsedRealtime() - d.updatedAt < 45_000;
        if (sSub != null) sSub.setText(d.status == null ? "Sin lector OBD" : d.status);
        setStat(0, fresh && d.rpm >= 0 ? String.valueOf(d.rpm) : "--", "rpm", t.text);
        boolean hasTemp = fresh && d.coolant != Integer.MIN_VALUE;
        setStat(1, hasTemp ? String.valueOf(d.coolant) : "--", "°C",
                hasTemp && d.coolant >= 105 ? t.warn : t.text);
        boolean hasV = fresh && d.volts > 0;
        // engine running: 13.2–14.8 V is the alternator charging; parked: below 12.2 V the battery is low
        boolean badV = hasV && (d.volts < 12.2f || d.volts > 15.0f);
        setStat(2, hasV ? String.format(es, "%.1f", d.volts) : "--", "V", badV ? t.warn : t.text);
        setStat(3, fresh && d.kmlNow > 0 ? String.format(es, "%.1f", Math.min(d.kmlNow, 99.9f)) : "--", "km/l", t.text);
        setStat(4, fresh && d.fuelRate >= 0 ? String.format(es, "%.1f", d.fuelRate) : "--",
                d.fuelRateEstimated ? "L/h ≈" : "L/h", t.text);
        setStat(5, fresh && d.load >= 0 ? String.valueOf(Math.round(d.load)) : "--", "%", t.text);
        setStat(6, fresh && d.throttle >= 0 ? String.valueOf(Math.round(d.throttle)) : "--", "%", t.text);
        setStat(7, fresh && d.fuelLevel >= 0 ? String.valueOf(Math.round(d.fuelLevel)) : "--", "%", t.text);
        if (mTrip != null) {
            mTrip.setText(d.tripKm > 0.1f && d.tripLiters > 0.01f
                    ? String.format(es, "Este viaje: %.1f km · %.2f L · %.1f km/l promedio", d.tripKm, d.tripLiters, d.tripKm / d.tripLiters)
                    : "Este viaje: todavía sin datos");
        }
        if (mCodes != null) {
            if (!d.connected) {
                mCodes.setText("Conecta el lector OBD (debajo del volante) y enciende el carro.");
                mCodes.setTextColor(t.muted);
            } else if (d.codes.length > 0 || d.pendingCodes.length > 0 || d.permanentCodes.length > 0) {
                StringBuilder message = new StringBuilder();
                if (d.codes.length > 0) message.append("Guardados: ").append(TextUtils.join(" · ", d.codes));
                if (d.pendingCodes.length > 0) {
                    if (message.length() > 0) message.append("\n");
                    message.append("Pendientes: ").append(TextUtils.join(" · ", d.pendingCodes));
                }
                if (d.permanentCodes.length > 0) {
                    if (message.length() > 0) message.append("\n");
                    message.append("Permanentes: ").append(TextUtils.join(" · ", d.permanentCodes));
                }
                mCodes.setText(message.toString());
                mCodes.setTextColor(t.warn);
            } else {
                boolean allRead = d.codesRead && d.pendingCodesRead && d.permanentCodesRead;
                mCodes.setText(d.mil ? "Check engine encendido (sin códigos leídos todavía)"
                        : allRead ? "Sin códigos de falla" : "Sin códigos conocidos; lectura incompleta");
                mCodes.setTextColor(d.mil ? t.warn : t.ok);
            }
        }
    }

    private void setStat(int i, String value, String unit, int color) {
        mVal[i].setText(value);
        mVal[i].setTextColor(color);
        mUnit[i].setText(value.equals("--") ? "" : unit);
    }

    private void confirmClearCodes() {
        Theme t = Theme.T;
        AlertDialog dlg = new AlertDialog.Builder(this, t.day
                ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("¿Borrar los códigos de falla?")
                .setMessage("Se apaga el check engine, pero si la falla sigue, vuelve a encenderse. "
                        + "Hazlo con el motor apagado y la llave en ON. Anota los códigos antes si los quieres guardar.")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Borrar", (x, w) -> ObdService.clearCodes(this))
                .create();
        dlg.setOnDismissListener(x -> hideSystemBars());
        dlg.show();
    }

    /** Shared Motor indicator for engine faults, temperature and scheduled service. */
    private void updateEngineAlerts() {
        ObdService.Data d = ObdService.last();
        boolean fresh = d.connected && SystemClock.elapsedRealtime() - d.updatedAt < 45_000;
        boolean hot = fresh && d.coolant != Integer.MIN_VALUE && d.coolant >= 108;
        boolean due = Maintenance.anyDue(this);
        CarScan.Report report = CarScan.load(this);
        boolean warn = due || (report != null && report.active()) || (fresh && (hot || d.mil || d.codes.length > 0));
        if (mDockLabel != null) {
            mDockLabel.setText(warn ? "Motor ⚠" : "Motor");
            mDockLabel.setTextColor(warn ? Theme.T.warn : Theme.T.text);
        }
        long now = SystemClock.elapsedRealtime();
        if (hot && now - hotWarnedAt > 5 * 60_000) {
            hotWarnedAt = now;
            Toast.makeText(this, "Motor caliente: " + d.coolant + " °C. Si sigue subiendo, oríllate y apágalo.",
                    Toast.LENGTH_LONG).show();
        } else if (due && !serviceWarned && getSystemService(PowerManager.class).isInteractive()) {
            serviceWarned = true;
            Toast.makeText(this, "Toca servicio. Revisa Motor.", Toast.LENGTH_SHORT).show();
        }
    }

    private static TextView findLabel(View v) {
        if (v instanceof TextView) return (TextView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = g.getChildCount() - 1; i >= 0; i--) {
                TextView t = findLabel(g.getChildAt(i));
                if (t != null) return t;
            }
        }
        return null;
    }

    // ───────────────────────────── dock ─────────────────────────────

    private View buildDock() {
        LinearLayout dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.HORIZONTAL);
        if (hasNavigation()) {
            View nav = tile(Glyph.WAZE, "Waze");
            nav.setOnClickListener(v -> openNavigation());
            dock.addView(nav, tileLp());
        }
        // nobody at home uses an iPhone: CarPlay lives in Apps; its slot shows the trip log
        addTile(dock, Glyph.FUEL, "Bitácora", cmp("com.ebrah.sentra.bitacora", "com.ebrah.sentra.bitacora.MainActivity"));
        addTile(dock, Glyph.PHONE, "Teléfono", BT_APP);
        View radio = tile(Glyph.RADIO, "Radio");
        radio.setOnClickListener(v -> showSheet("radio"));
        dock.addView(radio, tileLp());
        View usb = tile(Glyph.MUSIC, "Música USB");
        usb.setOnClickListener(v -> showSheet("usb"));
        dock.addView(usb, tileLp());
        View motor = tile(Glyph.ENGINE, "Motor");
        mDockLabel = findLabel(motor);
        motor.setOnClickListener(v -> showSheet("motor"));
        dock.addView(motor, tileLp());
        View apps = tile(Glyph.GRID, "Apps");
        apps.setOnClickListener(v -> showDrawer(true));
        dock.addView(apps, tileLp());
        return dock;
    }

    private static final ComponentName BT_APP =
            new ComponentName("com.xygala.bluetooth", "com.xygala.bluetooth.activity.GroupMainActivity");
    private static final ComponentName MUSIC_APP =
            new ComponentName("com.acloud.stub.localmusic", "com.acloud.stub.localmusic.QtActivity");

    private void addTile(LinearLayout dock, int glyph, String label, ComponentName target) {
        if (!exists(target)) return;
        View t = tile(glyph, label);
        t.setOnClickListener(v -> launch(target));
        dock.addView(t, tileLp());
    }

    private LinearLayout.LayoutParams tileLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
        lp.leftMargin = px(7);
        lp.rightMargin = px(7);
        return lp;
    }

    private View tile(int glyph, String label) {
        Theme th = Theme.T;
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{th.card, th.cardBottom});
        bg.setCornerRadius(px(22));
        bg.setStroke(Math.max(1, px(1.2f)), th.cardStroke);
        t.setBackground(bg);
        t.setElevation(px(6));

        FrameLayout halo = new FrameLayout(this);
        GradientDrawable haloBg = new GradientDrawable();
        haloBg.setShape(GradientDrawable.OVAL);
        haloBg.setColor(th.halo);
        haloBg.setStroke(Math.max(1, px(1)), (th.accent & 0x00FFFFFF) | 0x55000000);
        halo.setBackground(haloBg);
        halo.addView(new Glyph(this, glyph, th.glyph),
                new FrameLayout.LayoutParams(px(36), px(36), Gravity.CENTER));
        t.addView(halo, new LinearLayout.LayoutParams(px(70), px(70)));

        TextView tv = text(label, 17, th.text, "sans-serif-medium");
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(px(4), px(10), px(4), 0);
        t.addView(tv, new LinearLayout.LayoutParams(-1, -2));
        pressable(t);
        return t;
    }

    // ───────────────────────────── app drawer ─────────────────────────────

    private View buildDrawer() {
        Theme t = Theme.T;
        drawer = new FrameLayout(this);
        drawer.setBackgroundColor(t.drawerBg);
        drawer.setVisibility(View.GONE);
        drawer.setClickable(true);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(px(40), px(26), px(40), px(10));
        drawer.addView(col, match());

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = text("Aplicaciones", 32, t.text, "serif");
        titles.addView(title);
        drawerCount = text("", 15, t.muted, "sans-serif-medium");
        titles.addView(drawerCount);
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));
        header.addView(roundButton(Glyph.CLOSE, v -> showDrawer(false)),
                new LinearLayout.LayoutParams(px(62), px(62)));
        col.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        drawerGrid = new LinearLayout(this);
        drawerGrid.setOrientation(LinearLayout.VERTICAL);
        drawerGrid.setPadding(0, px(18), 0, px(20));
        scroll.addView(drawerGrid);
        col.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        return drawer;
    }

    private void fillDrawer() {
        Theme t = Theme.T;
        drawerGrid.removeAllViews();
        PackageManager pm = getPackageManager();
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> list = new ArrayList<>(pm.queryIntentActivities(i, 0));
        List<Object[]> apps = new ArrayList<>();
        for (ResolveInfo r : list) {
            if (getPackageName().equals(r.activityInfo.packageName)) continue;
            apps.add(new Object[]{r.loadLabel(pm).toString(), r});
        }
        Collections.sort(apps, (a, b) -> ((String) a[0]).compareToIgnoreCase((String) b[0]));
        drawerCount.setText(apps.size() + " apps instaladas · mantén presionado para ver info");

        final int cols = 8;
        LinearLayout row = null;
        for (int n = 0; n < apps.size(); n++) {
            if (n % cols == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                drawerGrid.addView(row, new LinearLayout.LayoutParams(-1, px(150)));
            }
            String label = (String) apps.get(n)[0];
            ResolveInfo r = (ResolveInfo) apps.get(n)[1];
            ComponentName cn = new ComponentName(r.activityInfo.packageName, r.activityInfo.name);

            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            ImageView icon = new ImageView(this);
            icon.setImageDrawable(r.loadIcon(pm));
            cell.addView(icon, new LinearLayout.LayoutParams(px(76), px(76)));
            TextView tv = text(label, 15, t.text, "sans-serif-medium");
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(px(6), px(10), px(6), 0);
            cell.addView(tv, new LinearLayout.LayoutParams(-1, -2));
            cell.setOnClickListener(v -> { launch(cn); showDrawer(false); });
            cell.setOnLongClickListener(v -> {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + cn.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return true;
            });
            pressable(cell);
            row.addView(cell, new LinearLayout.LayoutParams(0, -1, 1f));
        }
        if (row != null) for (int n = apps.size() % cols; n > 0 && n < cols; n++) {
            row.addView(new View(this), new LinearLayout.LayoutParams(0, -1, 1f));
        }
    }

    private void showDrawer(boolean show) {
        if (drawer == null) return;
        if (show) {
            fillDrawer();
            drawer.setAlpha(0f);
            drawer.setTranslationY(px(40));
            drawer.setVisibility(View.VISIBLE);
            drawer.animate().alpha(1f).translationY(0).setDuration(220).start();
        } else if (drawer.getVisibility() == View.VISIBLE) {
            drawer.animate().alpha(0f).translationY(px(40)).setDuration(180)
                    .withEndAction(() -> drawer.setVisibility(View.GONE)).start();
        }
    }

    // ───────────────────────────── widgets ─────────────────────────────

    private FrameLayout card() {
        Theme t = Theme.T;
        FrameLayout f = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{t.card, t.cardBottom});
        bg.setCornerRadius(px(24));
        bg.setStroke(Math.max(1, px(1.2f)), t.cardStroke);
        f.setBackground(bg);
        f.setElevation(px(8));
        f.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        return f;
    }

    private View roundButton(int glyph, View.OnClickListener l) {
        Theme t = Theme.T;
        FrameLayout f = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{t.card, t.cardBottom});
        bg.setShape(GradientDrawable.OVAL);
        bg.setStroke(Math.max(1, px(1.2f)), t.cardStroke);
        f.setBackground(bg);
        f.setElevation(px(4));
        f.addView(new Glyph(this, glyph, t.glyph), new FrameLayout.LayoutParams(px(26), px(26), Gravity.CENTER));
        f.setOnClickListener(l);
        pressable(f);
        return f;
    }

    private View smallButton(String label, View.OnClickListener l) {
        Theme t = Theme.T;
        TextView b = text(label, 26, t.text, "sans-serif-medium");
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor((t.card & 0x00FFFFFF) | 0xEE000000);
        bg.setStroke(Math.max(1, px(1)), t.cardStroke);
        b.setBackground(bg);
        b.setElevation(px(3));
        b.setOnClickListener(l);
        pressable(b);
        return b;
    }

    private View iconButton(int glyph, int size, View.OnClickListener l) {
        FrameLayout f = new FrameLayout(this);
        f.addView(new Glyph(this, glyph, Theme.T.text), new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        f.setOnClickListener(l);
        pressable(f);
        return f;
    }

    private void pressable(View v) {
        v.setOnTouchListener((view, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    view.animate().scaleX(0.94f).scaleY(0.94f).alpha(0.85f).setDuration(90).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    view.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(160).start();
                    break;
            }
            return false;
        });
    }

    private TextView text(String s, float size, int color, String family) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * k);
        t.setTextColor(color);
        t.setTypeface(Typeface.create(family, Typeface.NORMAL));
        return t;
    }

    private static FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    // ───────────────────────────── clock ─────────────────────────────

    private void updateClock() {
        Date now = new Date();
        // 12-hour clock as used in Mexico: "5:16" with a small "p. m."
        java.util.Calendar cal = java.util.Calendar.getInstance(); cal.setTime(now);
        String hm = new SimpleDateFormat("h:mm", es).format(now), ampm = cal.get(java.util.Calendar.AM_PM) == java.util.Calendar.AM ? " a. m." : " p. m.";
        android.text.SpannableString cs = new android.text.SpannableString(hm + ampm);
        cs.setSpan(new android.text.style.RelativeSizeSpan(0.36f), hm.length(), cs.length(), 0);
        clock.setText(cs);
        day.setText(cap(new SimpleDateFormat("EEEE", es).format(now)));
        date.setText(new SimpleDateFormat("d 'de' MMMM yyyy", es).format(now));
    }

    private static String cap(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    // ───────────────────────────── GPS ─────────────────────────────

    private final LocationListener locListener = new LocationListener() {
        @Override public void onLocationChanged(Location l) {
            lastFixAt = SystemClock.elapsedRealtime();
            lat = l.getLatitude();
            lon = l.getLongitude();
            lastSpeed = l.hasSpeed() ? l.getSpeed() * 3.6f : 0f;
            if (lastSpeed < 1.5f) lastSpeed = 0f;
            if (l.hasBearing() && lastSpeed > 3f) {
                String[] d = {"N", "NE", "E", "SE", "S", "SO", "O", "NO"};
                lastBearing = l.getBearing();
                bearingValid = true;
                int b = Math.round(lastBearing);
                lastHeading = d[Math.round(b / 45f) % 8] + "  " + (b % 360) + "°";
            } else if ("--".equals(lastHeading)) {
                lastHeading = "Detenido";
            }
            pushLocationToMap();
            maybeGeocode(l);
        }
        @Override public void onStatusChanged(String p, int s, Bundle e) { }
        @Override public void onProviderEnabled(String p) { }
        @Override public void onProviderDisabled(String p) { }
    };

    private void startLocation() {
        if (lm == null || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return;
        try {
            Location last = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if (last != null) {
                lat = last.getLatitude();
                lon = last.getLongitude();
                maybeGeocode(last);
            }
            pushLocationToMap();
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500, 0, locListener, Looper.getMainLooper());
        } catch (Exception ignored) { }
    }

    // ───────────────────────────── media sessions ─────────────────────────────

    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsListener = this::pickController;

    private void attachMedia() {
        ComponentName me = new ComponentName(this, MediaListener.class);
        try {
            msm.addOnActiveSessionsChangedListener(sessionsListener, me);
            pickController(msm.getActiveSessions(me));
        } catch (SecurityException e) {
            renderMedia();
            mSource.setText("CONTROL DE MÚSICA DESACTIVADO");
        }
    }

    /** Prefer: playing with metadata → anything with metadata → nothing. */
    private void pickController(List<MediaController> list) {
        MediaController best = null;
        int bestScore = 0;
        if (list != null) for (MediaController c : list) {
            if ("com.android.server.telecom".equals(c.getPackageName())) continue;
            PlaybackState s = c.getPlaybackState();
            int score = (c.getMetadata() != null ? 2 : 1) + (s != null && s.getState() == PlaybackState.STATE_PLAYING ? 4 : 0);
            if (score > bestScore) { best = c; bestScore = score; }
        }
        setController(best);
    }

    private final MediaController.Callback mediaCb = new MediaController.Callback() {
        @Override public void onMetadataChanged(MediaMetadata m) { renderMedia(); }
        @Override public void onPlaybackStateChanged(PlaybackState s) { renderMedia(); }
        @Override public void onSessionDestroyed() { setController(null); }
    };

    private void setController(MediaController c) {
        if (controller != null) controller.unregisterCallback(mediaCb);
        controller = c;
        if (controller != null) controller.registerCallback(mediaCb, ui);
        if (mTitle != null) renderMedia();
    }

    private static boolean isBluetooth(String pkg) {
        return pkg != null && (pkg.equals("com.android.bluetooth") || pkg.contains("bluetooth"));
    }

    private String sourceName(String pkg) {
        if (isBluetooth(pkg)) return "TU TELÉFONO · BLUETOOTH";
        if (pkg.equals(getPackageName())) return "MEMORIA USB";
        if (pkg.equals("com.spotify.music")) return "SPOTIFY";
        if (pkg.startsWith("com.zjinnova")) return "CARPLAY / ANDROID AUTO";
        return appLabel(pkg).toUpperCase(es);
    }

    private void trackBluetoothSong() {
        String artist = CarAudio.btArtist, title = CarAudio.btTitle;
        if (TextUtils.equals(artist, btArtArtist) && TextUtils.equals(title, btArtTitle)) return;
        btArtArtist = artist;
        btArtTitle = title;
        String key = ArtCache.key(artist, title);
        if (key.equals(btArtKey)) return;
        ArtCache.discardPending();
        btArtKey = key;
        btArtRequested = "";
        btArt = ArtCache.get(this, artist, title);
    }

    private Bitmap bluetoothArtwork() {
        trackBluetoothSong();
        if (btArt == null && !btArtKey.equals(btArtRequested) && online()) {
            String key = btArtKey;
            btArtRequested = key;
            ArtCache.fetch(this, btArtArtist, btArtTitle, () -> {
                if (isDestroyed() || !key.equals(btArtKey)) return;
                btArt = ArtCache.get(this, btArtArtist, btArtTitle);
                onAudioChanged();
            }, () -> {
                if (!isDestroyed() && key.equals(btArtKey)) btArtRequested = "";
            });
        }
        if (btArt == null && !btArtKey.isEmpty()) btArt = ArtCache.get(this, btArtArtist, btArtTitle);
        return btArt;
    }

    private static void showArtwork(ImageView view, Bitmap art) {
        view.setImageBitmap(art);
        view.setVisibility(art == null ? View.GONE : View.VISIBLE);
    }

    private void renderMedia() {
        MediaMetadata m = controller == null ? null : controller.getMetadata();
        PlaybackState s = controller == null ? null : controller.getPlaybackState();
        boolean playing = s != null && s.getState() == PlaybackState.STATE_PLAYING;

        // which source owns the card: a playing app session > phone over Bluetooth > FM radio > paused session
        if (playing && m != null) src = Src.SESSION;
        else if (CarAudio.btActive()) src = Src.BT;
        else if (CarAudio.radioOn) src = Src.RADIO;
        else src = m != null ? Src.SESSION : Src.NONE;

        if (src == Src.BT) {
            mPlayGlyph.setType(CarAudio.btPlaying ? Glyph.PAUSE : Glyph.PLAY);
            mSource.setText("SONANDO DESDE TU TELÉFONO · BLUETOOTH");
            mTitle.setText(CarAudio.btTitle == null || CarAudio.btTitle.isEmpty() ? "Música del teléfono" : CarAudio.btTitle);
            String sub = CarAudio.btArtist == null ? "" : CarAudio.btArtist;
            if (CarAudio.btAlbum != null && !CarAudio.btAlbum.isEmpty()) sub = sub.isEmpty() ? CarAudio.btAlbum : sub + " — " + CarAudio.btAlbum;
            mArtist.setText(sub);
            showArtwork(mArt, bluetoothArtwork());
            long el = CarAudio.btElapsedMs();
            long total = CarAudio.btTotalMs;
            CompanionServer.Snapshot phone = CompanionServer.current(CarAudio.btArtist, CarAudio.btTitle);
            if (phone != null) {
                el = phone.position + (phone.playing ? android.os.SystemClock.elapsedRealtime() - phone.arrived : 0);
                total = phone.duration;
            }
            if (total > 0 && el > total) el = total;
            mBar.setFraction(total > 0 && el >= 0 ? el / (float) total : 0f);
            mElapsed.setText(el < 0 ? "" : fmt(el));
            mDuration.setText(total > 0 ? fmt(total) : "");
            return;
        }
        if (src == Src.RADIO) {
            mPlayGlyph.setType(Glyph.PAUSE);
            mSource.setText("RADIO FM");
            mTitle.setText(CarAudio.radioFreq > 0 ? freqText() + " MHz" : "Radio FM");
            mArtist.setText("⏮ ⏭ cambian de estación");
            mArt.setVisibility(View.GONE);
            mBar.setFraction(CarAudio.radioFreq > 0 ? (CarAudio.radioFreq - 87500) / 20500f : 0f);
            mElapsed.setText("87.5");
            mDuration.setText("108.0");
            return;
        }
        mPlayGlyph.setType(playing ? Glyph.PAUSE : Glyph.PLAY);

        if (m == null) {
            mSource.setText("MÚSICA");
            mTitle.setText("Nada reproduciéndose");
            mArtist.setText("Pon Spotify en tu teléfono por Bluetooth");
            mArt.setVisibility(View.GONE);
            mBar.setFraction(0);
            mElapsed.setText("0:00");
            mDuration.setText("0:00");
            return;
        }
        String pkg = controller.getPackageName();
        mSource.setText((playing ? "SONANDO DESDE " : "EN PAUSA · ") + sourceName(pkg));
        String title = m.getString(MediaMetadata.METADATA_KEY_TITLE);
        String artist = m.getString(MediaMetadata.METADATA_KEY_ARTIST);
        if (artist == null) artist = m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
        String album = m.getString(MediaMetadata.METADATA_KEY_ALBUM);
        mTitle.setText(title == null || title.isEmpty() ? "Reproduciendo" : title);
        String sub = artist == null ? "" : artist;
        if (album != null && !album.isEmpty() && !album.equals(artist)) sub = sub.isEmpty() ? album : sub + " — " + album;
        mArtist.setText(sub);
        Bitmap art = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (art == null) art = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (art == null) art = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        showArtwork(mArt, art);
        updateProgress();
    }

    private String freqText() {
        int f = CarAudio.radioFreq;
        return f % 100 == 0 ? String.format(Locale.US, "%.1f", f / 1000f) : String.format(Locale.US, "%.2f", f / 1000f);
    }

    private void updateProgress() {
        if (src != Src.SESSION || controller == null || controller.getMetadata() == null) return;
        long dur = controller.getMetadata().getLong(MediaMetadata.METADATA_KEY_DURATION);
        PlaybackState s = controller.getPlaybackState();
        if (s == null) return;
        long pos = s.getPosition();
        if (s.getState() == PlaybackState.STATE_PLAYING) {
            pos += (long) ((SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime()) * s.getPlaybackSpeed());
        }
        if (dur > 0) pos = Math.min(pos, dur);
        mBar.setFraction(dur > 0 ? pos / (float) dur : 0f);
        mElapsed.setText(pos > 0 ? fmt(pos) : "0:00");
        mDuration.setText(dur > 0 ? fmt(dur) : "--:--");
    }

    private static String fmt(long ms) {
        long s = Math.max(0, ms / 1000);
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    private void togglePlay() {
        if (src == Src.BT) {
            if (CarAudio.btPlaying) CarAudio.btPause(this); else CarAudio.btPlay(this);
            CarAudio.btPlaying = !CarAudio.btPlaying;
            renderMedia();
            return;
        }
        if (src == Src.RADIO) { CarAudio.radioStop(this); renderMedia(); return; }
        if (controller == null) {
            // nothing playing yet: show the Bluetooth widget (no commands until the phone is streaming)
            showSheet("bt");
            return;
        }
        PlaybackState s = controller.getPlaybackState();
        if (s != null && s.getState() == PlaybackState.STATE_PLAYING) controller.getTransportControls().pause();
        else controller.getTransportControls().play();
    }

    private void mediaKey(int code) {
        boolean next = code == KeyEvent.KEYCODE_MEDIA_NEXT;
        if (src == Src.BT || (src == Src.NONE && CarAudio.btTitle != null)) {
            if (next) CarAudio.btNext(this); else CarAudio.btPrev(this);
            return;
        }
        if (src == Src.RADIO) {
            if (next) CarAudio.radioNextStation(this); else CarAudio.radioPrevStation(this);
            return;
        }
        if (controller != null) {
            if (code == KeyEvent.KEYCODE_MEDIA_NEXT) controller.getTransportControls().skipToNext();
            else controller.getTransportControls().skipToPrevious();
            return;
        }
        mediaKeyRaw(code);
    }

    private void mediaKeyRaw(int code) {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
    }

    private void openMediaApp() {
        if (src == Src.BT || src == Src.NONE) { showSheet("bt"); return; }
        if (src == Src.RADIO) { showSheet("radio"); return; }
        if (controller != null && getPackageName().equals(controller.getPackageName())) { showSheet("usb"); return; }
        if (controller != null) {
            if (isBluetooth(controller.getPackageName())) { launch(BT_APP); return; }
            Intent i = getPackageManager().getLaunchIntentForPackage(controller.getPackageName());
            if (i != null) { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return; }
        }
        launch(BT_APP);
    }

    // ───────────────────────────── launching ─────────────────────────────

    private static ComponentName cmp(String pkg, String cls) { return new ComponentName(pkg, cls); }

    private boolean exists(ComponentName cn) {
        try { getPackageManager().getActivityInfo(cn, 0); return true; }
        catch (PackageManager.NameNotFoundException e) { return false; }
    }

    private String appLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) { return pkg; }
    }

    private void launch(ComponentName cn) {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(cn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(i);
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, "No se pudo abrir la app", Toast.LENGTH_SHORT).show();
        }
    }

    // ───────────────────────────── navigation ─────────────────────────────

    private static final String WAZE = "com.waze";
    /** Offline navigation apps, in order of preference (work with a downloaded map, no internet). */
    private static final String[] OFFLINE_NAV = { "app.organicmaps", "net.osmand", "net.osmand.plus" };

    /** True when the head unit has working internet (e.g. the phone's hotspot). Internet is optional. */
    private boolean online() {
        return ArtCache.online(this);
    }

    private boolean installed(String pkg) { return getPackageManager().getLaunchIntentForPackage(pkg) != null; }

    private boolean hasNavigation() {
        if (installed(WAZE)) return true;
        for (String pkg : OFFLINE_NAV) if (installed(pkg)) return true;
        return false;
    }

    /** Opens an app by package; false if it is not installed or would not open. */
    private boolean openPackage(String pkg) {
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) return false;
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return true; }
        catch (ActivityNotFoundException | SecurityException e) { return false; }
    }

    /** Waze needs internet to search and route; without it, an offline maps app if there is one. */
    private void openNavigation() {
        if ((online() || CompanionServer.proxy() != null) && openPackage(WAZE)) return;
        for (String pkg : OFFLINE_NAV) if (openPackage(pkg)) return;
        if (openPackage(WAZE)) {
            Toast.makeText(this, "Sin internet: Waze no puede buscar rutas. Activa el hotspot del teléfono.",
                    Toast.LENGTH_LONG).show();
        } else {
            Toast.makeText(this, "No hay app de navegación: instala Waze u Organic Maps", Toast.LENGTH_LONG).show();
        }
    }

    private void openSettings() {
        ComponentName car = cmp("com.xyauto.Settings", "com.xyauto.Settings.MainActivity");
        if (exists(car)) launch(car);
        else startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }
}
