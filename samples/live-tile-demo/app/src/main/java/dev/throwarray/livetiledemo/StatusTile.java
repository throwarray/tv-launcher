package dev.throwarray.livetiledemo;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.Looper;
import android.widget.RemoteViews;

/**
 * Network / VPN / Bluetooth status as a live tile: the same indicators as the launcher's header, drawn by an app.
 * While this process is alive it watches for changes and pushes a fresh view; the launcher re-attaches whenever Home
 * comes back to the front, which refreshes it if the process was killed in between.
 */
public class StatusTile extends BroadcastReceiver {
    private static final int GOOD = 0xFFFFFFFF, DIM = 0xFF8A94A0, ON = 0xFFE0E6EE; // on = white, off = grey
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static Context appCtx;
    private static boolean watching;

    private static final Runnable REFRESH = new Runnable() {
        @Override public void run() {
            if (appCtx != null) render(appCtx);
            H.removeCallbacks(this);
            H.postDelayed(this, 15000); // safety net in case a change event is missed
        }
    };

    @Override
    public void onReceive(Context c, Intent i) {
        if (!LiveTile.handleAttach(i, StatusTile.class)) return;
        appCtx = c.getApplicationContext();
        watch(appCtx);
        render(appCtx);
    }

    private static void poke() {
        H.removeCallbacks(REFRESH);
        H.postDelayed(REFRESH, 300); // events arrive in bursts
    }

    private static void watch(Context c) {
        if (watching) return;
        watching = true;
        try {
            ((ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE)).registerNetworkCallback(
                    new NetworkRequest.Builder().build(), new ConnectivityManager.NetworkCallback() {
                        @Override public void onAvailable(Network n) { poke(); }
                        @Override public void onLost(Network n) { poke(); }
                        @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities nc) { poke(); }
                    });
        } catch (Exception ignored) {
        }
        IntentFilter f = new IntentFilter();
        f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        f.addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED);
        f.addAction("android.bluetooth.device.action.ACL_CONNECTED");
        f.addAction("android.bluetooth.device.action.ACL_DISCONNECTED");
        c.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent in) { poke(); }
        }, f);
        H.postDelayed(REFRESH, 15000);
    }

    private static android.app.PendingIntent screen(Context c, String action, int code) {
        return android.app.PendingIntent.getActivity(c, code,
                new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), 0);
    }

    @SuppressWarnings("deprecation")
    private static void render(Context c) {
        boolean wifi = false, eth = false, cell = false, vpn = false;
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc == null) continue;
                if (nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    vpn = true;
                } else if (nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    if (nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) eth = true;
                    else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifi = true;
                    else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) cell = true;
                }
            }
        } catch (Exception ignored) {
        }
        String btText = "BT n/a";
        int btColor = DIM;
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a != null) {
            try {
                if (!a.isEnabled()) {
                    btText = "BT off";
                } else {
                    boolean conn = false;
                    for (int p : new int[]{BluetoothProfile.HEADSET, BluetoothProfile.A2DP, 4 /* INPUT_DEVICE */}) {
                        try {
                            if (a.getProfileConnectionState(p) == BluetoothProfile.STATE_CONNECTED) conn = true;
                        } catch (Exception ignored) {
                        }
                    }
                    btText = conn ? "BT connected" : "BT on";
                    btColor = conn ? GOOD : ON;
                }
            } catch (SecurityException e) {
                btText = "BT ?";
            }
        }
        boolean online = eth || wifi || cell;
        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.tile_status);
        rv.setImageViewResource(R.id.net_i, eth ? R.drawable.ic_ethernet : R.drawable.ic_wifi);
        rv.setInt(R.id.net_i, "setColorFilter", online ? GOOD : DIM);
        rv.setContentDescription(R.id.net_i, eth ? "Ethernet" : wifi ? "Wi-Fi" : cell ? "Mobile" : "Offline");
        rv.setInt(R.id.vpn_i, "setColorFilter", vpn ? GOOD : DIM);
        rv.setContentDescription(R.id.vpn_i, vpn ? "VPN on" : "VPN off");
        rv.setInt(R.id.bt_i, "setColorFilter", btColor);
        rv.setFloat(R.id.net_i, "setAlpha", online ? 1f : 0.35f);
        rv.setFloat(R.id.vpn_i, "setAlpha", vpn ? 1f : 0.35f);
        rv.setFloat(R.id.bt_i, "setAlpha", btColor == DIM ? 0.35f : 1f);
        rv.setContentDescription(R.id.bt_i, btText);
        rv.setOnClickPendingIntent(R.id.net_i, screen(c, android.provider.Settings.ACTION_WIFI_SETTINGS, 1));
        rv.setOnClickPendingIntent(R.id.vpn_i, screen(c, android.provider.Settings.ACTION_VPN_SETTINGS, 2));
        rv.setOnClickPendingIntent(R.id.bt_i, screen(c, android.provider.Settings.ACTION_BLUETOOTH_SETTINGS, 3));
        LiveTile.push(c, StatusTile.class, rv);
    }
}
