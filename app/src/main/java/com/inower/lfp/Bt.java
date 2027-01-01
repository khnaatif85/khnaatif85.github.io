package com.inower.lfp;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothStatusCodes;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Bluetooth for the Inower screens. The screens call the methods marked JavascriptInterface (window.InowerBT);
 * everything that happens is reported back through window.inowerEvent(name, details).
 * All Bluetooth work runs on the main thread, one step after the other.
 */
@SuppressLint("MissingPermission") // missing() asks for every permission before any Bluetooth call
public final class Bt {
    private static final UUID SERVICE = id("fff0"), NOTIFY = id("fff1"), WRITE = id("fff2"), SWITCH_ON = id("2902");
    private static final int ASK = 7, ENABLE = 8;
    private static final long SEARCH_MS = 20000;

    private final int screens;
    private final MainActivity act;
    private final WebView web;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Long> lastSeen = new HashMap<>();
    private final Map<String, String> lastName = new HashMap<>();
    private final ArrayDeque<byte[]> queue = new ArrayDeque<>();

    private volatile boolean allowed;
    private BluetoothLeScanner scanner;
    private boolean searchAfterSettings, searchWhenOn;
    private long askedAt;
    private int silent;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic out;
    private boolean ready, writing;
    private int busy;

    Bt(MainActivity act, WebView web, int screens) {
        this.screens = screens;
        this.act = act;
        this.web = web;
        act.registerReceiver(power, new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED));
    }

    private static UUID id(String s) {
        return UUID.fromString("0000" + s + "-0000-1000-8000-00805f9b34fb");
    }

    /** Only the Inower screens may use these functions. */
    void allow(boolean yes) {
        allowed = yes;
        if (!yes) main.post(this::close);
    }

    // ------------------------------------------------------------------ called by the screens

    @JavascriptInterface
    public String about() {
        return "{\"app\":\"" + BuildConfig.VERSION_NAME + "\",\"screens\":" + screens + ",\"android\":" + Build.VERSION.SDK_INT + "}";
    }

    @JavascriptInterface
    public void scan() {
        run(this::search);
    }

    @JavascriptInterface
    public void stopScan() {
        run(() -> { searchAfterSettings = searchWhenOn = false; endSearch(0); });
    }

    @JavascriptInterface
    public void connect(String address) {
        run(() -> open(address));
    }

    @JavascriptInterface
    public void disconnect() {
        run(this::closeGatt);
    }

    @JavascriptInterface
    public void write(String hex) {
        byte[] b = bytes(hex);
        if (b == null) return;
        // Switching off can be an emergency: a switch command goes before every reading that is still waiting.
        boolean first = b.length == 13 && (b[2] == (byte) 0xD9 || b[2] == (byte) 0xDA);
        run(() -> {
            if (!ready) return;
            if (first) { queue.clear(); queue.addFirst(b); } else if (queue.size() < 40) queue.add(b);
            next();
        });
    }

    @JavascriptInterface
    public void settings(String what) {
        run(() -> {
            Intent i = "location".equals(what) ? new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                    : new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", act.getPackageName(), null));
            try {
                searchAfterSettings = true;
                act.startActivity(i);
            } catch (ActivityNotFoundException e) {
                searchAfterSettings = false;
            }
        });
    }

    /** The strip of the screen with the two switches, so that pulling one of them is not taken for a back gesture. */
    @JavascriptInterface
    public void strip(double top, double bottom) {
        run(() -> act.strip(top, bottom));
    }

    /** Colours as #rrggbb for the bars above and below the screens; dark means white symbols on it. */
    @JavascriptInterface
    public void bars(String top, boolean topDark, String bottom, boolean bottomDark) {
        run(() -> act.bars(top, topDark, bottom, bottomDark));
    }

    private void run(Runnable r) {
        main.post(() -> { if (allowed) safely(r); });
    }

    /** Android's Bluetooth service can stop in the middle of any call, for example when Bluetooth is switched off. */
    private void safely(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            Log.w("Inower", "Bluetooth stopped", e);
            lost();
        }
    }

    private void lost() {
        boolean was = ready, trying = gatt != null, looking = scanner != null;
        main.removeCallbacks(searchOver);
        scanner = null;
        closeGatt();
        if (was) say("closed", json("status", -1)); else if (trying) say("failed", json("why", "link", "text", "Bluetooth stopped"));
        if (looking) need("bluetooth", false);
    }

    private final BroadcastReceiver power = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            int s = i.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0);
            if (s == BluetoothAdapter.STATE_TURNING_OFF || s == BluetoothAdapter.STATE_OFF) lost();
            if (s == BluetoothAdapter.STATE_ON && searchWhenOn) run(Bt.this::search);
        }
    };

    // ------------------------------------------------------------------ searching

    private BluetoothAdapter adapter() {
        BluetoothManager m = (BluetoothManager) act.getSystemService(Context.BLUETOOTH_SERVICE);
        return m == null ? null : m.getAdapter();
    }

    private String[] missing() {
        String[] need = Build.VERSION.SDK_INT >= 31
                ? new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT}
                : new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        List<String> no = new ArrayList<>();
        for (String p : need) if (act.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) no.add(p);
        return no.toArray(new String[0]);
    }

    private void search() {
        searchWhenOn = false;
        BluetoothAdapter a = adapter();
        if (a == null || !act.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) { need("unsupported", false); return; }
        String[] no = missing();
        if (no.length > 0) {
            askedAt = SystemClock.elapsedRealtime();
            act.requestPermissions(no, ASK);
            return;
        }
        if (!a.isEnabled()) {
            try {
                act.startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), ENABLE);
            } catch (ActivityNotFoundException | SecurityException e) {
                need("bluetooth", false);
            }
            return;
        }
        if (Build.VERSION.SDK_INT <= 30 && !locationOn()) { need("location", false); return; }
        endSearch(-1);
        lastSeen.clear();
        scanner = a.getBluetoothLeScanner();
        if (scanner == null) { need("bluetooth", false); return; }
        scanner.startScan(null, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), found);
        say("scan", json("on", true));
        main.postDelayed(searchOver, SEARCH_MS);
    }

    private final Runnable searchOver = () -> safely(() -> endSearch(0));

    /** code: 0 finished, above 0 Android refused to search, below 0 say nothing */
    private void endSearch(int code) {
        main.removeCallbacks(searchOver);
        if (scanner != null) {
            try {
                BluetoothAdapter a = adapter();
                if (a != null && a.isEnabled()) scanner.stopScan(found);
            } catch (RuntimeException ignored) {
            }
            scanner = null;
            if (code >= 0) say("scan", code > 0 ? json("on", false, "error", code) : json("on", false));
        }
    }

    private boolean locationOn() {
        LocationManager l = (LocationManager) act.getSystemService(Context.LOCATION_SERVICE);
        if (l == null) return false;
        return Build.VERSION.SDK_INT >= 28 ? l.isLocationEnabled()
                : l.isProviderEnabled(LocationManager.GPS_PROVIDER) || l.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
    }

    private final ScanCallback found = new ScanCallback() {
        @Override
        public void onScanResult(int type, ScanResult r) {
            ScanRecord rec = r.getScanRecord();
            String name = rec == null ? null : rec.getDeviceName(), address = r.getDevice().getAddress();
            if (name == null || name.isEmpty()) name = r.getDevice().getName();
            if (name == null) name = "";
            boolean daly = false;
            if (rec != null && rec.getServiceUuids() != null) for (ParcelUuid u : rec.getServiceUuids()) if (SERVICE.equals(u.getUuid())) daly = true;
            Long before = lastSeen.get(address);
            long now = SystemClock.elapsedRealtime();
            if (before != null && now - before < 700 && name.equals(lastName.get(address))) return;
            lastSeen.put(address, now);
            lastName.put(address, name);
            if (scanner != null) say("found", json("id", address, "name", name, "rssi", r.getRssi(), "daly", daly));
        }

        @Override
        public void onScanFailed(int code) {
            endSearch(code);
        }
    };

    void answered(int code, int[] answers) {
        if (code != ASK) return;
        String[] no = missing();
        if (no.length == 0) { silent = 0; safely(this::search); return; }
        // After two refusals Android no longer shows its question and refuses at once; then only the settings page helps.
        boolean canAskAgain = answers.length == 0;
        for (String p : no) canAskAgain |= act.shouldShowRequestPermissionRationale(p);
        boolean notShown = SystemClock.elapsedRealtime() - askedAt < 500;
        silent = canAskAgain ? 0 : silent + 1;
        need("permission", !canAskAgain && (notShown || silent > 1));
    }

    void returned(int code, int result) {
        if (code != ENABLE) return;
        if (result == Activity.RESULT_OK) safely(this::search); else need("bluetooth", false);
    }

    void resumed() {
        if (searchAfterSettings) {
            searchAfterSettings = false;
            main.postDelayed(() -> { if (allowed) safely(this::search); }, 400);
        }
    }

    private void need(String what, boolean forever) {
        searchWhenOn = "bluetooth".equals(what);
        say("need", json("what", what, "forever", forever));
    }

    // ------------------------------------------------------------------ one battery

    private void open(String address) {
        endSearch(-1);
        closeGatt();
        BluetoothAdapter a = adapter();
        if (a == null || !BluetoothAdapter.checkBluetoothAddress(address) || missing().length > 0 || !a.isEnabled()) { failed("link", "Bluetooth is not ready"); return; }
        BluetoothDevice d = a.getRemoteDevice(address);
        gatt = d.connectGatt(act, false, events, BluetoothDevice.TRANSPORT_LE);
        if (gatt == null) failed("link", "Bluetooth is not ready");
    }

    private void failed(String why, String text) {
        closeGatt();
        say("failed", json("why", why, "text", text));
    }

    private void closeGatt() {
        ready = writing = false;
        busy = 0;
        out = null;
        queue.clear();
        main.removeCallbacks(writeStuck);
        if (gatt != null) {
            BluetoothGatt g = gatt;
            gatt = null;
            try {
                g.disconnect();
                g.close();
            } catch (RuntimeException ignored) {
            }
        }
    }

    /** Android reports these on its own threads; they are moved to the main thread and ignored for an old connection. */
    private final BluetoothGattCallback events = new BluetoothGattCallback() {
        private void on(BluetoothGatt g, Runnable r) {
            main.post(() -> { if (g == gatt) safely(r); });
        }

        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
            on(g, () -> {
                if (state == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    main.postDelayed(() -> safely(() -> { if (g == gatt && !g.discoverServices()) failed("link", "services"); }), 250);
                } else if (state == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                    boolean was = ready;
                    closeGatt();
                    if (was) say("closed", json("status", status)); else say("failed", json("why", "link", "text", "status " + status));
                }
            });
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            on(g, () -> {
                if (status != BluetoothGatt.GATT_SUCCESS) { failed("link", "status " + status); return; }
                BluetoothGattService s = g.getService(SERVICE);
                BluetoothGattCharacteristic in = s == null ? null : s.getCharacteristic(NOTIFY);
                out = s == null ? null : s.getCharacteristic(WRITE);
                if (in == null || out == null) { failed("notdaly", "no Daly service"); return; }
                g.setCharacteristicNotification(in, true);
                BluetoothGattDescriptor d = in.getDescriptor(SWITCH_ON);
                if (d == null) { nowReady(g); return; }
                boolean ok;
                if (Build.VERSION.SDK_INT >= 33) {
                    ok = g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS;
                } else {
                    d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    ok = g.writeDescriptor(d);
                }
                if (!ok) failed("link", "notify");
            });
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            on(g, () -> { if (!ready) { if (status == BluetoothGatt.GATT_SUCCESS) nowReady(g); else failed("link", "status " + status); } });
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            on(g, () -> { writing = false; main.removeCallbacks(writeStuck); next(); });
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) { // Android 13 and newer
            data(g, c, value);
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) { // Android 12 and older
            byte[] v = c.getValue();
            data(g, c, v == null ? new byte[0] : v.clone());
        }

        private void data(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            if (NOTIFY.equals(c.getUuid())) on(g, () -> say("data", json("hex", hex(value))));
        }
    };

    private void nowReady(BluetoothGatt g) {
        ready = true;
        say("ready", json("id", g.getDevice().getAddress()));
    }

    /** Sends one message at a time; Android refuses a second one while the first is on its way. */
    @SuppressWarnings("deprecation")
    private void next() {
        if (writing || !ready || gatt == null || out == null || queue.isEmpty()) return;
        byte[] b = queue.peek();
        int type = (out.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
        boolean ok;
        if (Build.VERSION.SDK_INT >= 33) {
            ok = gatt.writeCharacteristic(out, b, type) == BluetoothStatusCodes.SUCCESS;
        } else {
            out.setWriteType(type);
            out.setValue(b);
            ok = gatt.writeCharacteristic(out);
        }
        if (ok) {
            queue.poll();
            busy = 0;
            writing = true;
            main.postDelayed(writeStuck, 1200);
        } else if (++busy < 40) {
            main.postDelayed(() -> safely(this::next), 25);
        } else {
            busy = 0;
            queue.clear();
        }
    }

    private final Runnable writeStuck = () -> safely(() -> { writing = false; next(); });

    void close() {
        endSearch(-1);
        closeGatt();
    }

    /** the app is closing */
    void end() {
        allowed = false;
        main.removeCallbacksAndMessages(null);
        act.unregisterReceiver(power);
        close();
    }

    // ------------------------------------------------------------------ small helpers

    private void say(String event, JSONObject details) {
        if (allowed) web.evaluateJavascript("window.inowerEvent&&inowerEvent(" + JSONObject.quote(event) + "," + details + ")", null);
    }

    private static JSONObject json(Object... pairs) {
        JSONObject o = new JSONObject();
        try {
            for (int i = 0; i < pairs.length; i += 2) o.put((String) pairs[i], pairs[i + 1]);
        } catch (JSONException ignored) {
        }
        return o;
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16));
        return s.toString();
    }

    private static byte[] bytes(String hex) {
        if (hex == null || hex.length() % 2 != 0 || hex.length() > 40 || !hex.matches("[0-9a-f]*")) return null;
        byte[] b = new byte[hex.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        return b;
    }
}
