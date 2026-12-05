package com.ebrah.sentra;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Looper;
import android.os.Parcel;
import android.util.Log;

/**
 * Direct link to the head unit's Bluetooth SDK service (com.xygala.bluetooth/.service.blinkService, exported).
 *
 * The module only volunteers play/pause; song title, artist and length come back when they are asked for
 * with getMusicInfo() (serial command "MK"), which the stock BT screen does. This class speaks the service's
 * AIDL by hand (descriptor + transaction numbers taken from CHQbt.apk, see docs/especificaciones.md §5.1).
 * The service keeps callbacks in a RemoteCallbackList, so registering here does not displace the BT app.
 */
final class BtLink {
    private static final String TAG = "SentraBT";
    private static final String SVC = "com.blink.chqbt.IGocsdkService";
    private static final String CB = "com.blink.chqbt.IGocsdkCallback";
    private static final int TX_REGISTER = 2, TX_UNREGISTER = 3, TX_GET_MUSIC_INFO = 58;
    static final int TX_PLAY_PAUSE = 43, TX_NEXT = 46, TX_PREVIOUS = 45;
    private static final int CB_MUSIC_PLAYING = 15, CB_MUSIC_STOPPED = 16, CB_MUSIC_INFO = 41;
    // phone calls (transaction numbers from IGocsdkCallback$Stub$Proxy / IGocsdkService$Stub$Proxy in CHQbt.apk)
    private static final int CB_CALL_SUCCEED = 4, CB_INCOMING = 5, CB_HANG_UP = 6, CB_TALKING = 7,
            CB_HFP_LOCAL = 10, CB_HFP_REMOTE = 11, CB_OUTGOING_OR_TALKING = 42, CB_PHONE_BOOK = 30, CB_PHONE_BOOK_DONE = 32,
            CB_DISCOVERY = 36, CB_DISCOVERY_DONE = 37;
    private static final int TX_ANSWER = 33, TX_HANG_UP = 34, TX_DIAL = 35, TX_DTMF = 36,
            TX_TRANSFER = 37, TX_TRANSFER_BACK = 38, TX_PHONE_BOOK = 41;

    /** Call events, delivered on the main thread. */
    interface CallListener {
        void onIncoming(String number);
        void onOutgoing(String number);
        void onTalking(String number);
        void onHangUp();
        /** true = the call sounds in the car, false = on the phone itself. */
        void onAudioInCar(boolean car);
    }
    static CallListener calls;

    interface Listener { void onInfo(String title, String artist, String album, int totalMs); }

    private final Context ctx;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private IBinder service;
    private boolean bound;

    private final Binder callback = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code == INTERFACE_TRANSACTION) { reply.writeString(CB); return true; }
            if (code == CB_MUSIC_INFO) {
                data.enforceInterface(CB);
                String name = data.readString(), artist = data.readString();
                int a = data.readInt(), b = data.readInt(), c = data.readInt();
                String album = data.readString();
                Log.i(TAG, "onMusicInfo " + name + " / " + artist + " / " + album + " ints=" + a + "," + b + "," + c);
                main.post(() -> listener.onInfo(name, artist, album, a));
            } else if (code == CB_MUSIC_PLAYING || code == CB_MUSIC_STOPPED) {
                Log.i(TAG, code == CB_MUSIC_PLAYING ? "onMusicPlaying" : "onMusicStopped");
            } else if (code == CB_INCOMING || code == CB_TALKING || code == CB_OUTGOING_OR_TALKING || code == CB_CALL_SUCCEED) {
                data.enforceInterface(CB);
                String number = data.readString();
                Log.i(TAG, "call " + code + " " + number);
                main.post(() -> {
                    CallListener l = calls;
                    if (l == null) return;
                    if (code == CB_INCOMING) l.onIncoming(number);
                    else if (code == CB_TALKING) l.onTalking(number);
                    else l.onOutgoing(number);
                });
            } else if (code == CB_HANG_UP || code == CB_HFP_LOCAL || code == CB_HFP_REMOTE) {
                Log.i(TAG, "call " + code);
                main.post(() -> {
                    CallListener l = calls;
                    if (l == null) return;
                    if (code == CB_HANG_UP) l.onHangUp(); else l.onAudioInCar(code == CB_HFP_LOCAL);
                });
            } else if (code == CB_PHONE_BOOK) {
                data.enforceInterface(CB);
                String a = data.readString(), b = data.readString();
                main.post(() -> Contacts.add(ctx, a, b));
            } else if (code == CB_PHONE_BOOK_DONE) {
                main.post(() -> Contacts.done(ctx));
            } else if (code == CB_DISCOVERY) {
                data.enforceInterface(CB);
                Log.i(TAG, "onDiscovery " + data.readString() + " | " + data.readString());
            } else if (code == CB_DISCOVERY_DONE) {
                Log.i(TAG, "onDiscoveryDone");
            }
            if (reply != null) reply.writeNoException();
            return true;
        }
    };

    {
        callback.attachInterface(new IInterface() {
            @Override public IBinder asBinder() { return callback; }
        }, CB);
    }

    private final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n, IBinder b) {
            service = b;
            // onBind cleared blinkService.isBehind ("BT screen open"); onStartCommand sets it back,
            // otherwise the incoming-call screen and the wheel keys may behave as if the BT app were open
            try {
                ctx.startService(new Intent().setComponent(new ComponentName("com.xygala.bluetooth",
                        "com.xygala.bluetooth.service.blinkService")));
            } catch (Exception e) {
                Log.w(TAG, "startService failed", e);
            }
            call(TX_REGISTER, true);
            requestInfo();
            // contacts for the call screen: downloaded once, then kept on the head unit
            if (Contacts.count(ctx) == 0) phoneBook();
            Log.i(TAG, "linked to blinkService");
        }
        @Override public void onServiceDisconnected(ComponentName n) { service = null; }
    };

    BtLink(Context c, Listener l) { ctx = c.getApplicationContext(); listener = l; }

    void start() {
        if (bound) return;
        try {
            bound = ctx.bindService(new Intent().setComponent(new ComponentName("com.xygala.bluetooth",
                    "com.xygala.bluetooth.service.blinkService")), conn, Context.BIND_AUTO_CREATE);
        } catch (Exception e) {
            Log.w(TAG, "bind failed", e);
        }
    }

    void stop() {
        if (!bound) return;
        call(TX_UNREGISTER, true);
        try { ctx.unbindService(conn); } catch (Exception ignored) { }
        bound = false;
        service = null;
    }

    /** Asks the phone for title / artist / length; the answer arrives in onInfo. */
    void requestInfo() { call(TX_GET_MUSIC_INFO, false); }

    void answer() { call(TX_ANSWER, false); }
    void hangUp() { call(TX_HANG_UP, false); }
    /** Audio of the current call to the phone itself (true) or back to the car (false). */
    void transfer(boolean toPhone) { call(toPhone ? TX_TRANSFER : TX_TRANSFER_BACK, false); }
    void dial(String number) { callWith(TX_DIAL, d -> d.writeString(number)); }
    void dtmf(char key) { callWith(TX_DTMF, d -> d.writeInt(key)); }
    /** Downloads the phone's contacts again; they arrive in onPhoneBook (see Contacts). */
    void phoneBook() { call(TX_PHONE_BOOK, false); }

    /** Raw service call with String arguments (adb probe, see MainActivity "btProbe"). */
    void raw(int code, String... args) {
        Log.i(TAG, "probe call " + code + " " + java.util.Arrays.toString(args));
        callWith(code, d -> { for (String a : args) d.writeString(a); });
    }

    /** Music command straight to the module (TX_NEXT, TX_PREVIOUS, TX_PLAY_PAUSE). */
    void music(int tx) { call(tx, false); }

    private interface Args { void write(Parcel d); }

    private void call(int code, boolean withCallback) {
        callWith(code, withCallback ? d -> d.writeStrongBinder(callback) : null);
    }

    private void callWith(int code, Args args) {
        IBinder s = service;
        if (s == null) return;
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInterfaceToken(SVC);
            if (args != null) args.write(d);
            s.transact(code, d, r, 0);
            r.readException();
        } catch (Exception e) {
            Log.w(TAG, "call " + code + " failed: " + e);
        } finally {
            d.recycle();
            r.recycle();
        }
    }
}
