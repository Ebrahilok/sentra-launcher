package com.ebrah.sentra;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothSocket;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ObdService extends Service {
    static final String PREFS = "obd";
    private static final String TAG = "SentraOBD";
    private static final String SEARCHING = "Buscando lector…";
    private static final String BT_OFF = "Bluetooth de Android apagado";
    private static final String ENGINE_OFF = "Motor apagado";
    private static final String CLEAR = "com.ebrah.sentra.obd.CLEAR";
    private static final String RESCAN = "com.ebrah.sentra.obd.RESCAN";
    private static final String WIFI_HOST = "192.168.0.10";
    private static final int WIFI_PORT = 35000;
    private static final int COMMAND_TIMEOUT = 3000;
    private static final int MAX_RESPONSE = 16384;
    private static final float CHARGING_VOLTS = 13f;
    private static final long STANDBY_RETRY = 120000;
    private static final Pattern READER_NAME =
            Pattern.compile("obd|veepeak|elm|v-?link|obdcheck|vgate|icar", Pattern.CASE_INSENSITIVE);
    private static final UUID SPP = sigUuid(0x1101);
    private static final UUID CCCD = sigUuid(0x2902);
    private static final ParcelUuid BLE_FFF0 = new ParcelUuid(sigUuid(0xfff0));
    private static final ParcelUuid BLE_FFE0 = new ParcelUuid(sigUuid(0xffe0));
    private static final ParcelUuid BLE_18F0 = new ParcelUuid(sigUuid(0x18f0));
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static volatile Data latest = new Data();
    private static Listener listener;
    private static volatile ObdService instance;
    private ScanJob scanJob;
    interface ScanJob { void run(Link link) throws Exception; void failed(String reason); }
    static boolean runScan(ScanJob job) {
        ObdService service = instance;
        if (service == null) return false;
        synchronized (service.gate) {
            if (service.ready == null || service.scanJob != null) return false;
            service.scanJob = job;
            service.gate.notifyAll();
            return true;
        }
    }

    interface Listener { void onObd(Data d); }

    static final class Data {
        boolean connected;
        String status = SEARCHING;
        String transport;
        int rpm = -1, speed = -1;
        int coolant = Integer.MIN_VALUE, intake = Integer.MIN_VALUE;
        float load = -1, throttle = -1, maf = -1, fuelRate = -1;
        boolean fuelRateEstimated;
        float kmlNow = -1, tripKm, tripLiters, fuelLevel = -1, volts = -1;
        boolean mil;
        boolean codesRead, pendingCodesRead, permanentCodesRead;
        String[] codes = new String[0];
        String[] pendingCodes = new String[0], permanentCodes = new String[0];
        long updatedAt;

        Data() { }

        Data(Data from) {
            connected = from.connected;
            status = from.status;
            transport = from.transport;
            rpm = from.rpm;
            speed = from.speed;
            coolant = from.coolant;
            intake = from.intake;
            load = from.load;
            throttle = from.throttle;
            maf = from.maf;
            fuelRate = from.fuelRate;
            fuelRateEstimated = from.fuelRateEstimated;
            kmlNow = from.kmlNow;
            tripKm = from.tripKm;
            tripLiters = from.tripLiters;
            fuelLevel = from.fuelLevel;
            volts = from.volts;
            mil = from.mil;
            codesRead = from.codesRead;
            pendingCodesRead = from.pendingCodesRead;
            permanentCodesRead = from.permanentCodesRead;
            codes = from.codes.clone();
            pendingCodes = from.pendingCodes.clone();
            permanentCodes = from.permanentCodes.clone();
            updatedAt = from.updatedAt;
        }
    }

    static void start(Context c) { request(c, null); }
    static void clearCodes(Context c) { request(c, CLEAR); }
    static void rescan(Context c) { request(c, RESCAN); }
    static Data last() { return new Data(latest); }

    static void setBlinkAddress(Context c, String addr) {
        String normalized = addr == null ? "" : addr.replace(":", "").replace("-", "")
                .toUpperCase(Locale.ROOT);
        if (!normalized.isEmpty() && !normalized.matches("[0-9A-F]{12}")) {
            throw new IllegalArgumentException("Dirección blink inválida");
        }
        SharedPreferences preferences = c.getSharedPreferences(PREFS, MODE_PRIVATE);
        if (normalized.isEmpty()) preferences.edit().remove("blinkAddr").apply();
        else preferences.edit().putString("blinkAddr", normalized).apply();
        rescan(c);
    }

    static void setListener(Listener l) {
        listener = l;
        if (l != null) notifyListener(latest);
    }

    private static void request(Context c, String action) {
        try {
            c.startForegroundService(new Intent(c, ObdService.class).setAction(action));
        } catch (RuntimeException e) {
            Log.d(TAG, "Could not start OBD service", e);
        }
    }

    private static void notifyListener(Data snapshot) {
        MAIN.post(() -> {
            if (latest != snapshot || listener == null) return;
            try {
                listener.onObd(new Data(snapshot));
            } catch (RuntimeException e) {
                Log.d(TAG, "OBD listener failed", e);
            }
        });
    }

    private final Object gate = new Object();
    private SharedPreferences prefs;
    private Thread worker;
    private int generation;
    private boolean stopped;
    private Closeable active;
    private Link ready;
    private Link clearTarget;
    // Trip state and connection ownership are protected by gate.
    private float tripKm, tripL, totalKm, totalL;
    private long lastSeen, lastSave;

    private TripLog tripLog;

    @Override public void onCreate() {
        super.onCreate();
        tripLog = new TripLog(this);
        tripLog.start(this);
        instance = this;
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("obd", "Lector OBD-II",
                    NotificationManager.IMPORTANCE_MIN));
            Notification notification = new Notification.Builder(this, "obd")
                    .setSmallIcon(R.drawable.ic_launcher)
                    .setContentTitle("Leyendo datos OBD-II")
                    .setOngoing(true)
                    .build();
            startForeground(3, notification);
            prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
            if (!prefs.contains("mode")) prefs.edit().putString("mode", "auto").apply();
            lastSeen = prefs.getLong("lastSeen", 0);
            long age = System.currentTimeMillis() - lastSeen;
            if (lastSeen > 0 && age >= 0 && age <= 600000) {
                tripKm = prefs.getFloat("tripKm", 0);
                tripL = prefs.getFloat("tripL", 0);
            }
            totalKm = prefs.getFloat("totalKm", 0);
            totalL = prefs.getFloat("totalL", 0);
            show(0, SEARCHING);
        } catch (RuntimeException e) {
            Log.d(TAG, "Could not initialize OBD service", e);
            synchronized (gate) { stopped = true; }
            stopSelf();
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            Closeable old = null;
            String action = intent == null ? null : intent.getAction();
            synchronized (gate) {
                if (stopped) return START_NOT_STICKY;
                if (RESCAN.equals(action)) {
                    generation++;
                    prefs.edit().remove("addr").remove("transport").apply();
                    old = detach();
                    show(generation, SEARCHING);
                } else if (CLEAR.equals(action)) {
                    clearTarget = ready;
                    if (ready == null) Log.d(TAG, "Ignoring 04 without a connected reader");
                }
                gate.notifyAll();
                if (worker == null) {
                    worker = new Thread(this::work, "SentraOBD");
                    worker.start();
                }
            }
            closeQuietly(old);
        } catch (RuntimeException e) {
            Log.d(TAG, "OBD start request failed", e);
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        if (tripLog != null) tripLog.stop();
        Closeable old;
        synchronized (gate) {
            stopped = true;
            old = detach();
            try {
                if (prefs != null) saveTrip();
            } catch (RuntimeException e) {
                Log.d(TAG, "Could not save OBD trip", e);
            }
            publishSnapshot(new Data());
            gate.notifyAll();
        }
        if (worker != null) worker.interrupt();
        closeQuietly(old);
        instance = null;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private Closeable detach() {
        Closeable old = active;
        active = null;
        ready = null;
        clearTarget = null;
        ScanJob pending = scanJob;
        scanJob = null;
        if (pending != null) pending.failed("El lector se desconectó antes del escaneo");
        return old;
    }

    private boolean current(int attempt) {
        synchronized (gate) { return !stopped && generation == attempt; }
    }

    private void attach(int attempt, Closeable resource) throws IOException {
        synchronized (gate) {
            if (current(attempt)) {
                active = resource;
                return;
            }
        }
        closeQuietly(resource);
        throw new IOException("OBD attempt cancelled");
    }

    private void release(int attempt) {
        Closeable old = null;
        synchronized (gate) {
            if (current(attempt)) old = detach();
        }
        closeQuietly(old);
    }

    private static void closeQuietly(Closeable resource) {
        if (resource == null) return;
        try {
            resource.close();
        } catch (IOException | RuntimeException e) {
            Log.d(TAG, "Could not close OBD transport", e);
        }
    }

    private void show(int attempt, String status) {
        Data data = new Data();
        data.status = status;
        publish(attempt, data);
    }

    private void publish(int attempt, Data data) {
        synchronized (gate) {
            if (current(attempt)) publishSnapshot(data);
        }
    }

    private void publishSnapshot(Data data) {
        Data snapshot = new Data(data);
        snapshot.tripKm = tripKm;
        snapshot.tripLiters = tripL;
        latest = snapshot;
        notifyListener(snapshot);
    }

    private void saveTrip() {
        prefs.edit().putFloat("tripKm", tripKm).putFloat("tripL", tripL)
                .putFloat("totalKm", totalKm).putFloat("totalL", totalL)
                .putLong("lastSeen", lastSeen).apply();
        lastSave = SystemClock.elapsedRealtime();
    }

    private void record(int attempt, Data data, boolean read, long dt, long now) {
        synchronized (gate) {
            if (!current(attempt)) return;
            if (read) {
                lastSeen = System.currentTimeMillis();
                data.updatedAt = now;
            }
            if (dt > 0 && dt < 5000) {
                if (data.speed >= 0) {
                    float km = data.speed * dt / 3600000f;
                    tripKm += km;
                    totalKm += km;
                }
                if (data.fuelRate >= 0) {
                    float liters = data.fuelRate * dt / 3600000f;
                    tripL += liters;
                    totalL += liters;
                }
            }
            if (now - lastSave >= 30000) saveTrip();
            publishSnapshot(data);
        }
    }

    private void waitUntil(int attempt, long deadline, Link link) throws InterruptedException {
        synchronized (gate) {
            while (current(attempt) && (link == null || (clearTarget != link && scanJob == null))) {
                long remaining = deadline - SystemClock.elapsedRealtime();
                if (remaining <= 0) return;
                gate.wait(remaining);
            }
        }
    }

    private void work() {
        int previousAttempt = -1;
        int failures = 0;
        boolean batteryStandby = false;
        while (!Thread.currentThread().isInterrupted()) {
            int attempt;
            synchronized (gate) {
                if (stopped) return;
                attempt = generation;
            }
            if (attempt != previousAttempt) {
                failures = 0;
                batteryStandby = false;
                previousAttempt = attempt;
            }
            long delay;
            try {
                show(attempt, batteryStandby ? ENGINE_OFF : SEARCHING);
                Reader reader = findReader(attempt, batteryStandby);
                if (reader != null && current(attempt)) {
                    failures = 0;
                    if (reader.parkedVolts >= 0) {
                        showSleeping(attempt, reader.parkedVolts);
                        delay = STANDBY_RETRY;
                    } else {
                        batteryStandby = false;
                        Poller poller = new Poller(attempt, reader);
                        batteryStandby = poller.run();
                        delay = batteryStandby ? STANDBY_RETRY : 0;
                        if (batteryStandby) showSleeping(attempt, poller.data.volts);
                    }
                } else if (batteryStandby) {
                    show(attempt, ENGINE_OFF);
                    delay = STANDBY_RETRY;
                } else {
                    delay = ++failures >= 5 ? 60000 : 30000;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                Log.d(TAG, "OBD connection lost", e);
                show(attempt, batteryStandby ? ENGINE_OFF : "Lector desconectado");
                delay = batteryStandby ? STANDBY_RETRY : (++failures >= 5 ? 60000 : 30000);
            } finally {
                release(attempt);
            }
            try {
                waitUntil(attempt, SystemClock.elapsedRealtime() + delay, null);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void showSleeping(int attempt, float volts) {
        Data data = new Data();
        data.status = ENGINE_OFF;
        data.volts = volts;
        record(attempt, data, volts >= 0, 0, SystemClock.elapsedRealtime());
    }

    private Reader findReader(int attempt, boolean batteryStandby) throws InterruptedException {
        String mode = prefs.getString("mode", "auto");
        String blinkAddress = prefs.getString("blinkAddr", "");
        boolean blink = "blink".equals(mode) || ("auto".equals(mode) && !blinkAddress.isEmpty());
        boolean bt = !"ble".equals(mode) && !"wifi".equals(mode) && !"blink".equals(mode);
        boolean ble = !"bt".equals(mode) && !"wifi".equals(mode) && !"blink".equals(mode);
        boolean wifi = !"bt".equals(mode) && !"ble".equals(mode) && !"blink".equals(mode);
        String problem = "Lector no encontrado";
        boolean blinkAttempted = false;
        if (blink && !blinkAddress.isEmpty() && current(attempt)) {
            blinkAttempted = true;
            Reader blinkReader = tryReader(attempt, "blink", blinkAddress, null,
                    new HashSet<>(), batteryStandby);
            if (blinkReader != null) return blinkReader;
            problem = "Lector no responde";
        }
        BluetoothAdapter adapter = null;
        if (bt || ble) {
            try {
                BluetoothManager manager = getSystemService(BluetoothManager.class);
                adapter = manager == null ? null : manager.getAdapter();
                if (adapter == null || !adapter.isEnabled()) {
                    adapter = null;
                    problem = BT_OFF;
                    show(attempt, problem);
                }
            } catch (RuntimeException e) {
                adapter = null;
                Log.d(TAG, "Android Bluetooth is unavailable", e);
                problem = "Bluetooth de Android no disponible";
                show(attempt, problem);
            }
        }

        if (blink && "blink".equals(mode)) {
            show(attempt, problem);
            return null;
        }
        String remembered = prefs.getString("addr", "");
        String transport = prefs.getString("transport", "");
        Set<String> attempted = new HashSet<>();
        Reader reader;
        if (wifi && "wifi".equals(transport) && WIFI_HOST.equals(remembered)) {
            reader = tryReader(attempt, "wifi", WIFI_HOST, null, attempted, batteryStandby);
            if (reader != null) return reader;
        } else if (adapter != null && BluetoothAdapter.checkBluetoothAddress(remembered)) {
            try {
                if ((bt && "bt".equals(transport)) || (ble && "ble".equals(transport))) {
                    reader = tryReader(attempt, transport, remembered,
                            adapter.getRemoteDevice(remembered), attempted, batteryStandby);
                    if (reader != null) return reader;
                }
            } catch (RuntimeException e) {
                Log.d(TAG, "Saved OBD reader unavailable", e);
            }
        }
        if (adapter != null && bt && current(attempt)) {
            try {
                for (BluetoothDevice device : adapter.getBondedDevices()) {
                    if (!matches(device.getName())) continue;
                    reader = tryReader(attempt, "bt", device.getAddress(), device, attempted, batteryStandby);
                    if (reader != null) return reader;
                }
            } catch (RuntimeException e) {
                Log.d(TAG, "Could not list paired readers", e);
            }
        }
        if (adapter != null && ble && current(attempt)) {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED) {
                for (BluetoothDevice device : scan(attempt, adapter)) {
                    reader = tryReader(attempt, "ble", device.getAddress(), device, attempted, batteryStandby);
                    if (reader != null) return reader;
                }
            } else {
                problem = "BLE requiere permiso de ubicación";
                show(attempt, problem);
            }
        }
        if (wifi) {
            reader = tryReader(attempt, "wifi", WIFI_HOST, null, attempted, batteryStandby);
            if (reader != null) return reader;
        }
        if (blinkAttempted && (BT_OFF.equals(problem)
                || "Bluetooth de Android no disponible".equals(problem))) {
            problem = "Lector no responde";
        }
        show(attempt, problem);
        return null;
    }

    private static boolean matches(String name) {
        return name != null && READER_NAME.matcher(name).find();
    }

    private Reader tryReader(int attempt, String transport, String address,
                             BluetoothDevice device, Set<String> attempted, boolean batteryStandby)
            throws InterruptedException {
        if (!current(attempt) || !attempted.add(transport + "/" + address)) return null;
        try {
            Link link;
            switch (transport) {
                case "bt":
                    if (device.getBondState() != BluetoothDevice.BOND_BONDED) return null;
                    link = openClassic(attempt, device);
                    break;
                case "ble":
                    BleLink ble = new BleLink();
                    attach(attempt, ble);
                    ble.open(this, device);
                    link = ble;
                    break;
                case "blink":
                    link = openBlink(attempt, address);
                    break;
                default:
                    link = openWifi(attempt);
                    break;
            }
            if (batteryStandby) {
                // Check the reader's supply without talking to the ECU during standby.
                float volts = ElmParser.parseVolts(command(link, "ATRV"));
                if (volts < 0) throw new IOException("Invalid standby voltage");
                if (volts < CHARGING_VOLTS) return new Reader(link, transport, null, volts);
            }
            byte[] firstMap = initialize(link);
            synchronized (gate) {
                if (!current(attempt)) return null;
                if ("blink".equals(transport)) {
                    prefs.edit().putString("transport", transport).apply();
                } else {
                    prefs.edit().putString("addr", address).putString("transport", transport).apply();
                }
                ready = link;
            }
            return new Reader(link, transport, firstMap, -1);
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            Log.d(TAG, "Reader attempt failed (" + transport + "/" + address + "): " + e, e);
            release(attempt);
            return null;
        }
    }

    private Link openBlink(int attempt, String address) throws IOException, InterruptedException {
        Log.d(TAG, "Opening blink socket for " + address);
        LocalSocket socket = new LocalSocket();
        attach(attempt, socket);
        try {
            socket.connect(new LocalSocketAddress("/dev/socket/goc_spp",
                    LocalSocketAddress.Namespace.FILESYSTEM));
            InputStream input = socket.getInputStream();
            OutputStream output = socket.getOutputStream();
            output.write(address.getBytes(StandardCharsets.US_ASCII));
            output.flush();
            Thread.sleep(1500);
            socket.setSoTimeout(4000);
            long deadline = SystemClock.elapsedRealtime() + 20000;
            while (current(attempt) && SystemClock.elapsedRealtime() < deadline) {
                socket.setSoTimeout((int) Math.min(4000, deadline - SystemClock.elapsedRealtime()));
                StringBuilder raw = new StringBuilder();
                Log.d(TAG, "blink >> ATZ");
                output.write("ATZ\r".getBytes(StandardCharsets.US_ASCII));
                output.flush();
                try {
                    while (raw.length() < MAX_RESPONSE) {
                        int value = input.read();
                        if (value < 0) throw new IOException("blink socket ended");
                        raw.append((char) value);
                        if (value == '>') break;
                    }
                    if (raw.length() > 0 && raw.charAt(raw.length() - 1) == '>') {
                        logRaw("blink << ", raw);
                        socket.setSoTimeout(0);
                        return new SerialLink(socket, input, output);
                    }
                    throw new IOException("blink response too long without prompt");
                } catch (SocketTimeoutException e) {
                    logRaw("blink << ", raw);
                    Log.d(TAG, "blink ATZ timed out; retrying until 20 s");
                } catch (IOException e) {
                    logRaw("blink << ", raw);
                    String message = e.getMessage();
                    if (message == null || (!message.contains("Try again") && !message.contains("EAGAIN"))) {
                        throw e;
                    }
                    Log.d(TAG, "blink ATZ timed out; retrying until 20 s", e);
                }
            }
            throw new IOException(current(attempt) ? "blink prompt timeout after 20 s" : "blink attempt cancelled");
        } catch (IOException | InterruptedException | RuntimeException e) {
            closeQuietly(socket);
            throw e;
        }
    }

    private static void logRaw(String prefix, CharSequence raw) {
        for (int offset = 0; offset < raw.length(); offset += 1500) {
            Log.d(TAG, prefix + raw.subSequence(offset, Math.min(offset + 1500, raw.length())));
        }
    }

    private Link openClassic(int attempt, BluetoothDevice device) throws Exception {
        BluetoothManager manager = getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager.getAdapter();
        adapter.cancelDiscovery();
        try {
            return connectClassic(attempt, device.createInsecureRfcommSocketToServiceRecord(SPP));
        } catch (IOException | RuntimeException e) {
            release(attempt);
            if (!current(attempt)) throw e;
            Log.d(TAG, "SPP failed, trying RFCOMM channel 1", e);
        }
        adapter.cancelDiscovery();
        BluetoothSocket socket = (BluetoothSocket) device.getClass()
                .getMethod("createRfcommSocket", int.class).invoke(device, 1);
        return connectClassic(attempt, socket);
    }

    private Link connectClassic(int attempt, BluetoothSocket socket) throws IOException {
        attach(attempt, socket);
        timed(socket, 8000, socket::connect);
        return new SerialLink(socket, socket.getInputStream(), socket.getOutputStream());
    }

    private Link openWifi(int attempt) throws IOException {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        if (cm == null) throw new IOException("ConnectivityManager unavailable");
        Network network = cm.getActiveNetwork();
        if (!isWifi(cm, network)) {
            network = null;
            for (Network candidate : cm.getAllNetworks()) {
                if (isWifi(cm, candidate)) {
                    network = candidate;
                    break;
                }
            }
        }
        if (network == null) throw new IOException("No Wi-Fi network");
        Socket socket = network.getSocketFactory().createSocket();
        attach(attempt, socket);
        socket.connect(new InetSocketAddress(WIFI_HOST, WIFI_PORT), 3000);
        return new SerialLink(socket, socket.getInputStream(), socket.getOutputStream());
    }

    private static boolean isWifi(ConnectivityManager cm, Network network) {
        NetworkCapabilities capabilities = network == null ? null : cm.getNetworkCapabilities(network);
        return capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
    }

    private List<BluetoothDevice> scan(int attempt, BluetoothAdapter adapter) throws InterruptedException {
        try {
            BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
            if (scanner != null) {
                BleScan scan = new BleScan(scanner);
                attach(attempt, scan);
                return scan.collect();
            }
        } catch (IOException | RuntimeException e) {
            Log.d(TAG, "BLE scan failed", e);
        } finally {
            release(attempt);
        }
        return new ArrayList<>();
    }

    private static final class BleScan extends ScanCallback implements Closeable {
        private final BluetoothLeScanner scanner;
        private final Map<String, BluetoothDevice> results = new LinkedHashMap<>();
        private boolean closed, failed, started;

        BleScan(BluetoothLeScanner scanner) { this.scanner = scanner; }

        synchronized List<BluetoothDevice> collect() throws InterruptedException {
            if (closed) return new ArrayList<>();
            scanner.startScan(null, new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), this);
            started = true;
            long deadline = SystemClock.elapsedRealtime() + 10000;
            while (!closed && !failed) {
                long remaining = deadline - SystemClock.elapsedRealtime();
                if (remaining <= 0) break;
                wait(remaining);
            }
            return new ArrayList<>(results.values());
        }

        @Override public void onScanResult(int type, ScanResult result) {
            collectResult(result);
        }

        @Override public void onBatchScanResults(List<ScanResult> batch) {
            for (ScanResult result : batch) collectResult(result);
        }

        private synchronized void collectResult(ScanResult result) {
            if (closed) return;
            try {
                ScanRecord record = result.getScanRecord();
                BluetoothDevice device = result.getDevice();
                List<ParcelUuid> services = record == null ? null : record.getServiceUuids();
                boolean knownService = services != null && (services.contains(BLE_FFF0)
                        || services.contains(BLE_FFE0) || services.contains(BLE_18F0));
                if (knownService || matches(record == null ? null : record.getDeviceName())
                        || matches(device.getName())) {
                    results.put(device.getAddress(), device);
                }
            } catch (RuntimeException e) {
                Log.d(TAG, "Could not read BLE advertisement", e);
            }
        }

        @Override public synchronized void onScanFailed(int error) {
            Log.d(TAG, "BLE scan error " + error);
            failed = true;
            notifyAll();
        }

        @Override public void close() {
            synchronized (this) {
                if (closed) return;
                closed = true;
                notifyAll();
                if (!started) return;
            }
            scanner.stopScan(this);
        }
    }

    private static UUID sigUuid(int shortId) {
        return new UUID(((long) shortId << 32) | 0x1000, 0x800000805f9b34fbL);
    }

    interface Link {
        void exchange(byte[] command, int timeout, StringBuilder response)
                throws IOException, InterruptedException;
    }

    private interface IoAction { void run() throws IOException; }

    private static void timed(Closeable resource, int timeout, IoAction action) throws IOException {
        Deadline guard = new Deadline(resource);
        MAIN.postDelayed(guard, timeout);
        try {
            action.run();
        } finally {
            guard.finish();
            MAIN.removeCallbacks(guard);
        }
        if (guard.expired) throw new IOException("OBD transport timed out");
    }

    // Closing the resource also unblocks RFCOMM, which has no read-timeout API.
    private static final class Deadline implements Runnable {
        private final Closeable resource;
        private boolean finished;
        private volatile boolean expired;

        Deadline(Closeable resource) { this.resource = resource; }
        synchronized void finish() { finished = true; }

        @Override public void run() {
            synchronized (this) {
                if (finished) return;
                expired = true;
            }
            closeQuietly(resource);
        }
    }

    private static final class SerialLink implements Link {
        private final Closeable socket;
        private final InputStream input;
        private final OutputStream output;

        SerialLink(Closeable socket, InputStream input, OutputStream output) {
            this.socket = socket;
            this.input = new BufferedInputStream(input);
            this.output = output;
        }

        @Override public void exchange(byte[] command, int timeout, StringBuilder response)
                throws IOException {
            timed(socket, timeout, () -> {
                output.write(command);
                output.flush();
                while (response.length() < MAX_RESPONSE) {
                    int value = input.read();
                    if (value < 0) throw new IOException("ELM stream ended");
                    response.append((char) value);
                    if (value == '>') return;
                }
                throw new IOException("ELM response too long");
            });
        }
    }

    private static final class BleLink extends BluetoothGattCallback implements Link, Closeable {
        private static final int DISCOVERY = 1, DESCRIPTOR = 2, WRITE = 3;
        private static final int GATT_TIMEOUT = 5000;
        private BluetoothGatt gatt;
        private BluetoothGattCharacteristic notifyChar, writeChar;
        private BluetoothGattDescriptor cccd;
        private boolean connected, disconnected, closed;
        private int pending, operationStatus;
        private StringBuilder response;

        void open(Context context, BluetoothDevice device) throws IOException, InterruptedException {
            synchronized (this) {
                checkOpen();
                gatt = device.connectGatt(context, false, this, BluetoothDevice.TRANSPORT_LE);
                if (gatt == null) throw new IOException("Could not open GATT");
                long deadline = SystemClock.elapsedRealtime() + 10000;
                while (!connected) waitForEvent(deadline);

                pending = DISCOVERY;
                awaitOperation(gatt.discoverServices(), SystemClock.elapsedRealtime() + GATT_TIMEOUT);
                selectCharacteristics(gatt.getServices());
                if (!gatt.setCharacteristicNotification(notifyChar, true)) {
                    throw new IOException("Could not enable GATT notifications");
                }
                boolean notify = (notifyChar.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0;
                cccd.setValue(notify ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        : BluetoothGattDescriptor.ENABLE_INDICATION_VALUE);
                pending = DESCRIPTOR;
                awaitOperation(gatt.writeDescriptor(cccd), SystemClock.elapsedRealtime() + GATT_TIMEOUT);
            }
        }

        private void selectCharacteristics(List<BluetoothGattService> services) throws IOException {
            int best = -1;
            for (BluetoothGattService service : services) {
                UUID uuid = service.getUuid();
                boolean assignedBase = uuid.getLeastSignificantBits() == 0x800000805f9b34fbL
                        && (uuid.getMostSignificantBits() & 0xffff0000ffffffffL) == 0x1000;
                if (assignedBase && (uuid.getMostSignificantBits() >>> 32) <= 0x18ff
                        && !uuid.equals(BLE_18F0.getUuid())) continue;
                for (BluetoothGattCharacteristic receive : service.getCharacteristics()) {
                    int receiveProps = receive.getProperties();
                    BluetoothGattDescriptor descriptor = receive.getDescriptor(CCCD);
                    if ((receiveProps & (BluetoothGattCharacteristic.PROPERTY_NOTIFY
                            | BluetoothGattCharacteristic.PROPERTY_INDICATE)) == 0 || descriptor == null) continue;
                    for (BluetoothGattCharacteristic send : service.getCharacteristics()) {
                        int sendProps = send.getProperties();
                        if ((sendProps & (BluetoothGattCharacteristic.PROPERTY_WRITE
                                | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) == 0) continue;
                        int score = preference(receive.getUuid(), 0xfff1, 0xffe1, 0x2af0)
                                + preference(send.getUuid(), 0xfff2, 0xffe1, 0x2af1);
                        if (score <= best) continue;
                        best = score;
                        notifyChar = receive;
                        writeChar = send;
                        cccd = descriptor;
                    }
                }
            }
            if (writeChar == null) throw new IOException("No ELM GATT characteristics");
            boolean withResponse = (writeChar.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0;
            writeChar.setWriteType(withResponse ? BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    : BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        }

        private static int preference(UUID uuid, int a, int b, int c) {
            return uuid.equals(sigUuid(a)) || uuid.equals(sigUuid(b)) || uuid.equals(sigUuid(c)) ? 1 : 0;
        }

        @Override public synchronized void exchange(byte[] command, int timeout, StringBuilder raw)
                throws IOException, InterruptedException {
            checkOpen();
            long deadline = SystemClock.elapsedRealtime() + timeout;
            response = raw;
            try {
                for (int offset = 0; offset < command.length; offset += 20) {
                    writeChar.setValue(Arrays.copyOfRange(command, offset, Math.min(command.length, offset + 20)));
                    pending = WRITE;
                    awaitOperation(gatt.writeCharacteristic(writeChar), deadline);
                }
                while (raw.indexOf(">") < 0 && raw.length() < MAX_RESPONSE) waitForEvent(deadline);
                if (raw.indexOf(">") < 0) throw new IOException("ELM response too long");
            } finally {
                response = null;
            }
        }

        private void awaitOperation(boolean started, long deadline) throws IOException, InterruptedException {
            if (!started) throw new IOException("Could not start GATT operation " + pending);
            while (pending != 0) waitForEvent(deadline);
            checkOpen();
            if (operationStatus != BluetoothGatt.GATT_SUCCESS) {
                throw new IOException("GATT status " + operationStatus);
            }
        }

        private void checkOpen() throws IOException {
            if (closed || disconnected) throw new IOException("GATT disconnected");
        }

        private void waitForEvent(long deadline) throws IOException, InterruptedException {
            checkOpen();
            long remaining = deadline - SystemClock.elapsedRealtime();
            if (remaining <= 0) throw new IOException("GATT operation timed out");
            wait(remaining);
        }

        @Override public synchronized void onConnectionStateChange(BluetoothGatt source, int status, int state) {
            if (closed || source != gatt) return;
            connected = status == BluetoothGatt.GATT_SUCCESS && state == BluetoothProfile.STATE_CONNECTED;
            if (status != BluetoothGatt.GATT_SUCCESS || state == BluetoothProfile.STATE_DISCONNECTED) {
                disconnected = true;
            }
            notifyAll();
        }

        @Override public synchronized void onServicesDiscovered(BluetoothGatt source, int status) {
            complete(source, DISCOVERY, status);
        }

        @Override public synchronized void onDescriptorWrite(BluetoothGatt source,
                                                              BluetoothGattDescriptor descriptor, int status) {
            if (descriptor == cccd) complete(source, DESCRIPTOR, status);
        }

        @Override public synchronized void onCharacteristicWrite(BluetoothGatt source,
                                                                  BluetoothGattCharacteristic characteristic,
                                                                  int status) {
            if (characteristic == writeChar) complete(source, WRITE, status);
        }

        private void complete(BluetoothGatt source, int operation, int status) {
            if (closed || source != gatt || pending != operation) return;
            operationStatus = status;
            pending = 0;
            notifyAll();
        }

        @Override public synchronized void onCharacteristicChanged(BluetoothGatt source,
                                                                    BluetoothGattCharacteristic characteristic) {
            if (closed || source != gatt || characteristic != notifyChar || response == null) return;
            byte[] bytes = characteristic.getValue();
            if (bytes == null) return;
            for (byte value : bytes) {
                int size = response.length();
                if (size >= MAX_RESPONSE || (size > 0 && response.charAt(size - 1) == '>')) break;
                response.append((char) (value & 0xff));
            }
            notifyAll();
        }

        @Override public void close() {
            BluetoothGatt old;
            synchronized (this) {
                if (closed) return;
                closed = true;
                old = gatt;
                gatt = null;
                notifyAll();
            }
            if (old == null) return;
            try {
                old.disconnect();
            } finally {
                old.close();
            }
        }
    }

    private static final class Reader {
        final Link link;
        final String transport;
        final byte[] firstMap;
        final float parkedVolts;

        Reader(Link link, String transport, byte[] firstMap, float parkedVolts) {
            this.link = link;
            this.transport = transport;
            this.firstMap = firstMap;
            this.parkedVolts = parkedVolts;
        }
    }

    static String command(Link link, String request, int timeout) throws IOException, InterruptedException {
        StringBuilder raw = new StringBuilder();
        Log.d(TAG, ">> " + request);
        try {
            link.exchange((request + "\r").getBytes(StandardCharsets.US_ASCII), timeout, raw);
            return raw.toString();
        } finally {
            int offset = 0;
            do {
                int end = Math.min(offset + 1500, raw.length());
                Log.d(TAG, "<< " + raw.substring(offset, end));
                offset = end;
            } while (offset < raw.length());
        }
    }

    private static String command(Link link, String request) throws IOException, InterruptedException {
        return command(link, request, COMMAND_TIMEOUT);
    }

    private static byte[] initialize(Link link) throws IOException, InterruptedException {
        long start = SystemClock.elapsedRealtime();
        command(link, "ATZ", 5000);
        long remaining = 1500 - (SystemClock.elapsedRealtime() - start);
        if (remaining > 0) Thread.sleep(remaining);
        for (String setup : new String[]{"ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP6", "ATSH7E0", "ATCRA7E8"}) {
            String response = command(link, setup);
            if (!ElmParser.hasLine(response, "OK") && !"ATAT1".equals(setup)) {
                throw new IOException("ELM rejected " + setup);
            }
        }
        String response = command(link, "0100");
        byte[] map = ElmParser.parsePid(response, 0x00, 4);
        if (map == null && !ElmParser.noData(response)) throw new IOException("Invalid 0100 response");
        return map;
    }

    private final class Poller {
        private final int attempt;
        private final Link link;
        private final Data data = new Data();
        private final String connectedStatus;
        private byte[] firstMap;
        private boolean[] supported;
        private int nextExtension;
        private long nextMap, nextFast, nextSlow, nextCodes;
        private long lastRunning, lastPoll, lowSince = -1;
        private boolean parked;
        private boolean read;

        Poller(int attempt, Reader reader) {
            this.attempt = attempt;
            link = reader.link;
            firstMap = reader.firstMap;
            data.connected = true;
            data.transport = reader.transport;
            String label = "blink".equals(reader.transport) ? "estéreo"
                    : "wifi".equals(reader.transport) ? "Wi-Fi"
                    : reader.transport.toUpperCase(Locale.ROOT);
            connectedStatus = "Conectado (" + label + ")";
            data.status = connectedStatus;
            long now = SystemClock.elapsedRealtime();
            lastRunning = now;
            nextMap = firstMap == null ? now + 2000 : now;
        }

        // True means the low-voltage standby should release the transport.
        boolean run() throws IOException, InterruptedException {
            publish(attempt, data);
            while (current(attempt)) {
                read = false;
                ScanJob job;
                synchronized (gate) { job = scanJob; scanJob = null; }
                if (job != null) {
                    try { job.run(link); }
                    catch (Exception e) { job.failed(e.toString()); throw new IOException("Scan failed", e); }
                    lastPoll = 0;
                    nextCodes = 0;
                }
                if (takeClearRequest()) {
                    String response = command(link, "04");
                    if (ElmParser.clearAcknowledged(response)) {
                        refreshCodes();
                        nextCodes = SystemClock.elapsedRealtime() + 120000;
                    } else {
                        Log.d(TAG, "ECU did not acknowledge 04");
                    }
                }
                long now = SystemClock.elapsedRealtime();
                if (parked) {
                    if (now >= nextSlow && pollParked()) return true;
                    record(attempt, data, read, 0, SystemClock.elapsedRealtime());
                    if (parked) waitUntil(attempt, nextSlow, link);
                    continue;
                }
                if (now >= nextMap) loadMaps();
                data.rpm = ElmParser.word(pid(0x0c, 2), 4);
                long rpmTime = SystemClock.elapsedRealtime();
                if (data.rpm > 0) {
                    lastRunning = rpmTime;
                } else if (rpmTime - lastRunning >= 180000) {
                    park();
                    record(attempt, data, read, 0, rpmTime);
                    continue;
                }
                data.speed = ElmParser.unsigned(pid(0x0d, 1));
                if (supports(0x5e)) {
                    data.fuelRate = ElmParser.scaledWord(pid(0x5e, 2), 20f);
                    data.fuelRateEstimated = false;
                    data.maf = -1;
                } else {
                    data.maf = ElmParser.scaledWord(pid(0x10, 2), 100f);
                    data.fuelRate = data.maf < 0 ? -1 : data.maf * 0.3287f;
                    data.fuelRateEstimated = data.fuelRate >= 0;
                }
                data.kmlNow = data.speed > 3 && data.fuelRate > 0.2f ? data.speed / data.fuelRate : -1;
                long sampleTime = SystemClock.elapsedRealtime();
                long dt = lastPoll == 0 ? 0 : sampleTime - lastPoll;
                lastPoll = sampleTime;
                if (sampleTime >= nextFast) {
                    data.load = ElmParser.percent(pid(0x04, 1));
                    data.throttle = ElmParser.percent(pid(0x11, 1));
                    nextFast = sampleTime + 2000;
                }
                if (sampleTime >= nextSlow) {
                    data.coolant = ElmParser.temperature(pid(0x05, 1));
                    data.intake = ElmParser.temperature(pid(0x0f, 1));
                    data.fuelLevel = ElmParser.percent(pid(0x2f, 1));
                    data.volts = readVolts();
                    nextSlow = sampleTime + 10000;
                }
                if (sampleTime >= nextCodes) {
                    refreshCodes();
                    nextCodes = sampleTime + 120000;
                }
                record(attempt, data, read, dt, SystemClock.elapsedRealtime());
                waitUntil(attempt, now + 500, link);
            }
            return false;
        }

        private void loadMaps() throws IOException, InterruptedException {
            if (supported == null) {
                byte[] map = firstMap;
                firstMap = null;
                if (map == null) map = ElmParser.parsePid(command(link, "0100", 10000), 0, 4);
                if (map == null) {
                    nextMap = SystemClock.elapsedRealtime() + 2000;
                    return;
                }
                read = true;
                supported = new boolean[0x61];
                ElmParser.addMap(supported, 0, map);
                nextExtension = 0x20;
                nextFast = nextSlow = nextCodes = 0;
            }
            while (nextExtension <= 0x40 && supports(nextExtension)) {
                byte[] extension = pid(nextExtension, 4);
                if (extension == null) {
                    nextMap = SystemClock.elapsedRealtime() + 10000;
                    return;
                }
                ElmParser.addMap(supported, nextExtension, extension);
                nextExtension += 0x20;
            }
            nextMap = Long.MAX_VALUE;
        }

        private boolean supports(int pid) {
            return supported != null && supported[pid];
        }

        private byte[] pid(int pid, int length) throws IOException, InterruptedException {
            if (!supports(pid)) return null;
            String request = String.format(Locale.ROOT, "01%02X", pid);
            byte[] value = ElmParser.parsePid(command(link, request), pid, length);
            if (value != null) read = true;
            return value;
        }

        private float readVolts() throws IOException, InterruptedException {
            float volts = ElmParser.parseVolts(command(link, "ATRV"));
            if (volts >= 0) read = true;
            return volts;
        }

        private void refreshCodes() throws IOException, InterruptedException {
            byte[] monitor = pid(0x01, 1);
            if (monitor != null) data.mil = (monitor[0] & 0x80) != 0;
            String[] codes = ElmParser.parseCodes(command(link, "03"));
            if (codes != null) {
                data.codes = codes;
                data.codesRead = true;
                read = true;
            }
            String[] pending = ElmParser.parseCodes(command(link, "07"), 0x47);
            if (pending != null) { data.pendingCodes = pending; data.pendingCodesRead = true; }
            String[] permanent = ElmParser.parseCodes(command(link, "0A"), 0x4a);
            if (permanent != null) { data.permanentCodes = permanent; data.permanentCodesRead = true; }
        }

        private boolean takeClearRequest() {
            synchronized (gate) {
                if (!current(attempt) || clearTarget != link) return false;
                clearTarget = null;
                return true;
            }
        }

        private void park() {
            parked = true;
            data.status = ENGINE_OFF;
            data.speed = -1;
            data.load = data.throttle = data.maf = data.fuelRate = data.kmlNow = -1;
            data.fuelRateEstimated = false;
            lastPoll = 0;
            lowSince = -1;
            nextSlow = 0;
        }

        private boolean pollParked() throws IOException, InterruptedException {
            float previous = data.volts;
            data.volts = readVolts();
            long now = SystemClock.elapsedRealtime();
            nextSlow = now + 30000;
            // A rise to charging voltage is the wake signal while only ATRV is polled.
            if (data.volts >= CHARGING_VOLTS && previous < CHARGING_VOLTS) {
                parked = false;
                data.status = connectedStatus;
                lastRunning = now;
                supported = null;
                nextMap = nextFast = nextSlow = nextCodes = 0;
            }
            if (data.volts >= 0 && data.volts < 12.4f) {
                if (lowSince < 0) lowSince = now;
                if (now - lowSince >= 300000) {
                    record(attempt, data, read, 0, now);
                    return true;
                }
            } else {
                lowSince = -1;
            }
            return false;
        }
    }

    static final class ElmParser {
        private ElmParser() { }

        private static final Pattern WHITESPACE = Pattern.compile("\\s+");
        private static final Pattern BUS_INIT = Pattern.compile("^BUSINIT(?::)?(?:\\.\\.\\.)?(?:OK)?");
        private static final Pattern HEX = Pattern.compile("[0-9A-F]+");
        private static final Pattern INDEXED = Pattern.compile("^([0-9A-F]):([0-9A-F]+)$");
        private static final Pattern VOLTAGE = Pattern.compile("[0-9]+(?:\\.[0-9]+)?V");

        private static List<String> lines(String raw) {
            List<String> lines = new ArrayList<>();
            for (String line : raw.split("[\\r\\n>]+")) {
                line = WHITESPACE.matcher(line.toUpperCase(Locale.ROOT)).replaceAll("");
                if (line.startsWith("SEARCHING...")) line = line.substring("SEARCHING...".length());
                line = BUS_INIT.matcher(line).replaceFirst("");
                if (!line.isEmpty()) lines.add(line);
            }
            return lines;
        }

        private static boolean hasLine(String raw, String token) {
            return lines(raw).contains(token);
        }

        private static boolean clearAcknowledged(String raw) {
            for (String line : lines(raw)) {
                if (line.matches("44(?:00)*")) return true;
            }
            return false;
        }

        private static boolean noData(String raw) {
            for (String line : lines(raw)) {
                switch (line) {
                    case "NODATA":
                    case "UNABLETOCONNECT":
                    case "ERROR":
                    case "?":
                    case "STOPPED":
                    case "CANERROR":
                    case "BUSERROR":
                    case "BUSINITERROR":
                        return true;
                    default:
                        break;
                }
            }
            return false;
        }

        static byte[] parsePid(String raw, int pid, int length) {
            String prefix = String.format(Locale.ROOT, "41%02X", pid);
            for (String line : lines(raw)) {
                if (!line.startsWith(prefix) || line.length() < 4 + length * 2
                        || (line.length() & 1) != 0 || !HEX.matcher(line).matches()) continue;
                byte[] value = new byte[length];
                for (int i = 0; i < length; i++) value[i] = (byte) hexByte(line, 4 + i * 2);
                return value;
            }
            return null;
        }

        static float parseVolts(String raw) {
            for (String line : lines(raw)) {
                if (!VOLTAGE.matcher(line).matches()) continue;
                float value = Float.parseFloat(line.substring(0, line.length() - 1));
                return Float.isInfinite(value) ? -1 : value;
            }
            return -1;
        }

        // Each indexed ISO-TP block is one ECU response. A missing block is not an empty list.
        static String[] parseCodes(String raw) { return parseCodes(raw, 0x43); }

        static String[] parseCodes(String raw, int response) {
            Set<String> codes = new LinkedHashSet<>();
            boolean valid = false;
            StringBuilder block = new StringBuilder();
            int next = -1;
            for (String line : lines(raw)) {
                Matcher matcher = INDEXED.matcher(line);
                if (matcher.matches()) {
                    int index = Character.digit(matcher.group(1).charAt(0), 16);
                    if (index == 0 && next != 0) {
                        valid |= addCodes(codes, block.toString(), response);
                        block.setLength(0);
                        next = 0;
                    }
                    if (index == next) {
                        block.append(matcher.group(2));
                        next = (index + 1) & 0xf;
                    } else {
                        valid |= addCodes(codes, block.toString(), response);
                        block.setLength(0);
                        next = -1;
                    }
                } else {
                    valid |= addCodes(codes, block.toString(), response);
                    block.setLength(0);
                    next = -1;
                    valid |= addCodes(codes, line, response);
                }
            }
            valid |= addCodes(codes, block.toString(), response);
            return valid ? codes.toArray(new String[0]) : null;
        }

        private static boolean addCodes(Set<String> codes, String frame, int response) {
            if (!frame.startsWith(String.format(Locale.ROOT, "%02X", response)) || frame.length() < 4 || (frame.length() & 1) != 0
                    || !HEX.matcher(frame).matches()) return false;
            int count = hexByte(frame, 2);
            if (frame.length() < 4 + count * 4) return false;
            for (int i = 0; i < count; i++) {
                int offset = 4 + i * 4;
                int a = hexByte(frame, offset);
                int b = hexByte(frame, offset + 2);
                if ((a | b) == 0) continue;
                codes.add(String.format(Locale.ROOT, "%c%01X%01X%02X",
                        "PCBU".charAt(a >>> 6), (a >>> 4) & 3, a & 0xf, b));
            }
            return true;
        }

        private static int hexByte(String line, int offset) {
            return Character.digit(line.charAt(offset), 16) * 16
                    + Character.digit(line.charAt(offset + 1), 16);
        }

        private static void addMap(boolean[] supported, int base, byte[] map) {
            for (int bit = 0; bit < 32; bit++) {
                supported[base + bit + 1] = (map[bit / 8] & (0x80 >>> (bit % 8))) != 0;
            }
        }

        private static int unsigned(byte[] value) { return value == null ? -1 : value[0] & 0xff; }
        private static int temperature(byte[] value) { return value == null ? Integer.MIN_VALUE : unsigned(value) - 40; }
        private static float percent(byte[] value) { return value == null ? -1 : unsigned(value) * 100f / 255f; }

        private static int word(byte[] value, int divisor) {
            return value == null ? -1 : ((value[0] & 0xff) * 256 + (value[1] & 0xff)) / divisor;
        }

        private static float scaledWord(byte[] value, float divisor) {
            return value == null ? -1 : word(value, 1) / divisor;
        }
    }
}
