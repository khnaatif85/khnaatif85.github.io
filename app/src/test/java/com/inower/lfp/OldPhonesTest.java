package com.inower.lfp;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.os.Build;
import android.os.Looper;
import android.provider.Settings;
import android.webkit.ValueCallback;
import android.webkit.WebView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowBluetoothGatt;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Bluetooth on Android 7, 9, 10, 11 and 12: older phones ask for Location, newer ones for Nearby devices. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24, 28, 29, 30, 31})
public class OldPhonesTest {
    private static final String BATTERY = "A4:C1:38:00:40:52";
    private final List<String> said = new ArrayList<>();
    private MainActivity act;
    private Bt bt;
    private BluetoothAdapter adapter;
    private LocationManager location;
    private boolean old;

    private static UUID id(String s) {
        return UUID.fromString("0000" + s + "-0000-1000-8000-00805f9b34fb");
    }

    private void wait(int ms) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    private String last() {
        return said.isEmpty() ? "" : said.get(said.size() - 1);
    }

    private boolean heard(String part) {
        for (String s : said) if (s.contains(part)) return true;
        return false;
    }

    private void locationOn(boolean on) {
        if (Build.VERSION.SDK_INT >= 28) shadowOf(location).setLocationEnabled(on);
        else {
            shadowOf(location).setProviderEnabled(LocationManager.GPS_PROVIDER, on);
            shadowOf(location).setProviderEnabled(LocationManager.NETWORK_PROVIDER, on);
        }
    }

    @Before
    public void start() {
        old = Build.VERSION.SDK_INT <= 30;
        act = Robolectric.buildActivity(MainActivity.class).setup().get();
        wait(16000); // the logo goes away by itself, whatever happens
        shadowOf(act.getPackageManager()).setSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE, true);
        adapter = BluetoothAdapter.getDefaultAdapter();
        shadowOf(adapter).setEnabled(true);
        location = (LocationManager) act.getSystemService(Context.LOCATION_SERVICE);
        bt = new Bt(act, new WebView(act) {
            @Override
            public void evaluateJavascript(String s, ValueCallback<String> c) {
                said.add(s);
            }
        }, 1);
        bt.allow(true);
    }

    private ScanCallback searching() {
        assertEquals(1, shadowOf(adapter.getBluetoothLeScanner()).getScanCallbacks().size());
        return shadowOf(adapter.getBluetoothLeScanner()).getScanCallbacks().iterator().next();
    }

    private void allowAll() {
        shadowOf(act.getApplication()).grantPermissions(old ? new String[]{Manifest.permission.ACCESS_FINE_LOCATION}
                : new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT});
    }

    @Test
    @Config(sdk = {26, 27, 28, 29, 30, 31}) // the simulator has no Bluetooth connections below Android 8
    public void asksSearchesConnectsReadsAndSwitches() throws Exception {
        locationOn(false);
        bt.scan();
        wait(50);
        String[] asked = shadowOf(act).getLastRequestedPermission().requestedPermissions;
        assertArrayEquals(old ? new String[]{Manifest.permission.ACCESS_FINE_LOCATION}
                : new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT}, asked);
        act.onRequestPermissionsResult(7, asked, new int[]{PackageManager.PERMISSION_DENIED});
        bt.answered(7, new int[]{PackageManager.PERMISSION_DENIED});
        assertTrue(last(), last().contains("\"permission\""));

        allowAll();
        bt.answered(7, new int[]{PackageManager.PERMISSION_GRANTED});
        wait(50);
        if (old) {
            assertTrue(last(), last().contains("\"location\"")); // Location is switched off on the phone
            bt.settings("location");
            wait(50);
            Intent i = shadowOf(act).getNextStartedActivity();
            assertNotNull(i);
            assertEquals(Settings.ACTION_LOCATION_SOURCE_SETTINGS, i.getAction());
            locationOn(true);
            bt.resumed();
            wait(500);
        }
        assertTrue(said.toString(), heard("\"scan\",{\"on\":true}"));

        BluetoothDevice d = adapter.getRemoteDevice(BATTERY);
        shadowOf(d).setName("DL-4052");
        searching().onScanResult(1, new ScanResult(d, null, -58, 1));
        wait(20);
        assertTrue(last(), last().contains("\"found\"") && last().contains("DL-4052") && last().contains("-58"));

        bt.connect(BATTERY);
        wait(20);
        assertEquals(0, shadowOf(adapter.getBluetoothLeScanner()).getScanCallbacks().size());
        BluetoothGatt g = shadowOf(d).getBluetoothGatts().get(0);
        ShadowBluetoothGatt sg = org.robolectric.shadow.api.Shadow.extract(g);
        BluetoothGattCallback events = sg.getGattCallback();
        BluetoothGattService s = new BluetoothGattService(id("fff0"), BluetoothGattService.SERVICE_TYPE_PRIMARY);
        BluetoothGattCharacteristic in = new BluetoothGattCharacteristic(id("fff1"), BluetoothGattCharacteristic.PROPERTY_NOTIFY, BluetoothGattCharacteristic.PERMISSION_READ);
        in.addDescriptor(new BluetoothGattDescriptor(id("2902"), BluetoothGattDescriptor.PERMISSION_WRITE));
        BluetoothGattCharacteristic out = new BluetoothGattCharacteristic(id("fff2"), BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE, BluetoothGattCharacteristic.PERMISSION_WRITE);
        s.addCharacteristic(in);
        s.addCharacteristic(out);
        sg.addDiscoverableService(s);
        sg.allowCharacteristicNotification(in);
        sg.notifyConnection(BATTERY);
        wait(400);
        if (!heard("\"ready\"")) { // the pretend Android does not answer every step by itself
            events.onServicesDiscovered(g, BluetoothGatt.GATT_SUCCESS);
            wait(20);
        }
        if (!heard("\"ready\"")) {
            events.onDescriptorWrite(g, in.getDescriptor(id("2902")), BluetoothGatt.GATT_SUCCESS);
            wait(20);
        }
        assertTrue(said.toString(), heard("\"ready\""));

        in.setValue(new byte[]{(byte) 0xA5, 1, (byte) 0x90});
        events.onCharacteristicChanged(g, in); // this is how Android 12 and older deliver a reading
        wait(20);
        assertTrue(last(), last().contains("\"data\"") && last().contains("a50190"));

        bt.write("a540d90800000000000000c6");
        bt.write("a540d9080000000000000000c6");
        wait(20);
        assertArrayEquals(new byte[]{(byte) 0xA5, 0x40, (byte) 0xD9, 8, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 0xC6}, sg.getLatestWrittenBytes());

        events.onConnectionStateChange(g, 8, BluetoothProfile.STATE_DISCONNECTED);
        wait(20);
        assertTrue(last(), last().contains("\"closed\""));
    }

    @Test
    public void saysWhenBluetoothIsOff() {
        allowAll();
        locationOn(true);
        shadowOf(adapter).setEnabled(false);
        bt.scan();
        wait(50);
        Intent i = shadowOf(act).getNextStartedActivity();
        assertNotNull(i);
        assertEquals(BluetoothAdapter.ACTION_REQUEST_ENABLE, i.getAction());
        bt.returned(8, 0);
        assertTrue(last(), last().contains("\"bluetooth\""));
    }

    @Test
    public void switchingBluetoothOffWhileSearchingIsShown() {
        allowAll();
        locationOn(true);
        bt.scan();
        wait(50);
        assertTrue(last(), last().contains("\"scan\""));
        shadowOf(adapter).setEnabled(false);
        act.sendBroadcast(new Intent(BluetoothAdapter.ACTION_STATE_CHANGED).putExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.STATE_TURNING_OFF));
        wait(50);
        assertTrue(said.toString(), last().contains("\"bluetooth\""));
        shadowOf(adapter).setEnabled(true);
        act.sendBroadcast(new Intent(BluetoothAdapter.ACTION_STATE_CHANGED).putExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.STATE_ON));
        wait(50);
        assertTrue(said.toString(), last().contains("\"scan\",{\"on\":true}")); // and it goes on by itself
    }

    @Test
    public void closingTheQuestionIsNotAFinalNo() {
        bt.scan();
        wait(50);
        String[] asked = shadowOf(act).getLastRequestedPermission().requestedPermissions;
        int[] no = new int[asked.length];
        java.util.Arrays.fill(no, PackageManager.PERMISSION_DENIED);
        wait(3000); // the question was on the screen for a while
        bt.answered(7, no);
        assertTrue(last(), last().contains("\"forever\":false"));
        bt.scan();
        wait(50);
        bt.answered(7, no); // refused at once: Android does not show the question any more
        assertTrue(last(), last().contains("\"forever\":true"));
    }

    @Test
    public void otherPagesCannotUseBluetooth() {
        allowAll();
        locationOn(true);
        bt.allow(false);
        wait(20);
        bt.scan();
        wait(50);
        assertTrue(said.isEmpty());
        assertFalse(heard("scan"));
    }
}
