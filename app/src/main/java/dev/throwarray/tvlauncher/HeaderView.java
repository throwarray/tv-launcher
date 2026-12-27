package dev.throwarray.tvlauncher;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;

/** Top bar: clock + date, network / VPN / Bluetooth icons, notification bell with count, settings, menu. */
final class HeaderView extends LinearLayout {

    static volatile int netKind;          // 0 none, 1 Wi-Fi, 2 Ethernet, 3 mobile
    static volatile boolean vpnOn, btOn, btConn;
    static Runnable onChange;             // the launcher redraws the status bar when this changes

    static void notifyStatus() {
        Runnable r = onChange;
        if (r != null) r.run();
    }

    private final ImageView netI, vpnI, btI;
    private final FrameLayout netBtn, vpnBtn, btBtn;
    private final FrameLayout notifBtn, settingsBtn, menuBtn;
    private final TextView notifBadge;
    private final FrameLayout recentsBtn;
    private final Handler main = new Handler(Looper.getMainLooper());
    private ConnectivityManager cm;
    private boolean started;

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            refreshNet();
            refreshBt();
        }
    };

    private final ConnectivityManager.NetworkCallback netCb = new ConnectivityManager.NetworkCallback() {
        @Override public void onAvailable(Network n) { poke(); }
        @Override public void onLost(Network n) { poke(); }
        @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities c) { poke(); }
    };

    private final BroadcastReceiver btRx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { poke(); }
    };

    HeaderView(Context c) {
        super(c);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);


        netBtn = UI.iconButton(c, R.drawable.ic_wifi, "Network");
        vpnBtn = UI.iconButton(c, R.drawable.ic_vpn, "VPN");
        btBtn = UI.iconButton(c, R.drawable.ic_bluetooth, "Bluetooth");
        netI = (ImageView) netBtn.getChildAt(0);
        vpnI = (ImageView) vpnBtn.getChildAt(0);
        btI = (ImageView) btBtn.getChildAt(0);
        netI.setColorFilter(UI.DIM, PorterDuff.Mode.SRC_IN);
        vpnI.setColorFilter(UI.DIM, PorterDuff.Mode.SRC_IN);
        btI.setColorFilter(UI.DIM, PorterDuff.Mode.SRC_IN);
        netBtn.setOnClickListener(settings(Settings.ACTION_WIFI_SETTINGS, Settings.ACTION_WIRELESS_SETTINGS));
        vpnBtn.setOnClickListener(settings(Settings.ACTION_VPN_SETTINGS, Settings.ACTION_WIRELESS_SETTINGS));
        btBtn.setOnClickListener(settings(Settings.ACTION_BLUETOOTH_SETTINGS));
        recentsBtn = UI.iconButton(c, R.drawable.ic_recents, "Recent apps");
        notifBtn = UI.iconButton(c, R.drawable.ic_notifications, "Notifications");
        settingsBtn = UI.iconButton(c, R.drawable.ic_settings, "Settings");
        menuBtn = UI.iconButton(c, R.drawable.ic_menu, "Launcher menu");

        notifBadge = new TextView(c);
        notifBadge.setTextColor(UI.TEXT);
        notifBadge.setTextSize(11);
        notifBadge.setGravity(Gravity.CENTER);
        notifBadge.setMinWidth(UI.dp(c, 18));
        notifBadge.setPadding(UI.dp(c, 4), 0, UI.dp(c, 4), 0);
        notifBadge.setBackground(UI.rect(0xFFE53935, UI.dp(c, 9), 0, 0));
        notifBtn.addView(notifBadge, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));

        int gap = UI.dp(c, 8), size = UI.dp(c, 44);
        View[] buttons = {};
        for (View v : buttons) {
            LayoutParams lp = new LayoutParams(size, size);
            lp.leftMargin = gap;
            addView(v, lp);
        }
        setNotifCount(0);
    }

    private static ImageView status(Context c, int res, String desc) {
        ImageView v = new ImageView(c);
        v.setImageResource(res);
        v.setContentDescription(desc);
        int p = UI.dp(c, 6);
        v.setPadding(p, p, p, p);
        v.setColorFilter(UI.DIM, PorterDuff.Mode.SRC_IN);
        return v;
    }

    /** Opens the first system screen in the list that exists on this device (falls back to Settings). */
    private OnClickListener settings(final String... actions) {
        return new OnClickListener() {
            @Override public void onClick(View v) {
                Context c = getContext();
                for (String a : actions) {
                    try {
                        launch(c, new Intent(a)); // same task, so Back returns to the launcher
                        return;
                    } catch (Exception ignored) {
                    }
                }
                try {
                    launch(c, new Intent(Settings.ACTION_SETTINGS));
                } catch (Exception ignored) {
                }
            }
        };
    }

    void setActions(final Runnable notif, final Runnable settings, final Runnable menu) {
        notifBtn.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { notif.run(); } });
        settingsBtn.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { settings.run(); } });
        menuBtn.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { menu.run(); } });
    }

    /** Long-press on the gear opens the launcher's own settings. */
    void setSettingsLongAction(final Runnable r) {
        settingsBtn.setOnLongClickListener(new OnLongClickListener() {
            @Override public boolean onLongClick(View v) { r.run(); return true; }
        });
    }

    void setRecentsAction(final Runnable r) {
        recentsBtn.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { r.run(); } });
    }

    /** Opens a system screen as a result of the launcher, so it stays on our back stack. */
    static void launch(Context c, Intent i) {
        if (c instanceof android.app.Activity) ((android.app.Activity) c).startActivityForResult(i, 0);
        else c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /** Tries each intent in order, opening the first that exists; falls back to the device's settings. */
    static void launchFirst(Context c, Intent... intents) {
        for (Intent i : intents) {
            try {
                launch(c, i);
                return;
            } catch (Exception ignored) {
            }
        }
        openSettings(c);
    }

    /** Opens the device's own settings screen: a known preferred screen first, then the generic Settings. */
    static void openSettings(Context c) {
        String[][] preferred = {{"com.amazon.tv.launcher", "com.amazon.tv.launcher.ui.MainSettingsActivity"}};
        for (String[] p : preferred) {
            try {
                launch(c, new Intent().setComponent(new android.content.ComponentName(p[0], p[1])));
                return;
            } catch (Exception ignored) {
            }
        }
        try {
            launch(c, new Intent(Settings.ACTION_SETTINGS));
        } catch (Exception ignored) {
        }
    }


    /** The status bar sits to the right of the clock, in the same row. */
    void setStatusBar(View v) {
        addView(v, new LayoutParams(0, -2, 1f));
    }

    void setStatusVisible(boolean visible) {
        int v = visible ? VISIBLE : GONE;
        netBtn.setVisibility(v);
        vpnBtn.setVisibility(v);
        btBtn.setVisibility(v);
    }


    View notifButton() {
        return notifBtn;
    }

    void setNotifCount(int n) {
        notifBadge.setVisibility(n > 0 ? VISIBLE : GONE);
        notifBadge.setText(n > 99 ? "99+" : String.valueOf(n));
    }

    void start() {
        if (started) return;
        started = true;
        Context c = getContext();
        cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        try {
            cm.registerNetworkCallback(new NetworkRequest.Builder().build(), netCb);
        } catch (Exception ignored) {
        }
        IntentFilter f = new IntentFilter();
        f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        f.addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED);
        f.addAction("android.bluetooth.device.action.ACL_CONNECTED");
        f.addAction("android.bluetooth.device.action.ACL_DISCONNECTED");
        c.registerReceiver(btRx, f);
        refresh.run();
    }

    void stop() {
        if (!started) return;
        started = false;
        try {
            cm.unregisterNetworkCallback(netCb);
        } catch (Exception ignored) {
        }
        try {
            getContext().unregisterReceiver(btRx);
        } catch (Exception ignored) {
        }
        main.removeCallbacks(refresh);
    }

    private void poke() { // callbacks fire in bursts and off the main thread; settle, then refresh
        main.removeCallbacks(refresh);
        main.postDelayed(refresh, 300);
    }

    private static void tint(ImageView v, int color) {
        v.setColorFilter(color, PorterDuff.Mode.SRC_IN);
    }

    @SuppressWarnings("deprecation")
    private void refreshNet() {
        boolean wifi = false, eth = false, cell = false, vp = false;
        try {
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc == null) continue;
                if (nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    vp = true;
                } else if (nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    if (nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) eth = true;
                    else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifi = true;
                    else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) cell = true;
                }
            }
        } catch (Exception ignored) {
        }
        if (eth) {
            netI.setImageResource(R.drawable.ic_ethernet);
            netI.setContentDescription("Ethernet");
        } else if (cell) {
            netI.setImageResource(R.drawable.ic_cell);
            netI.setContentDescription("Mobile network");
        } else {
            netI.setImageResource(R.drawable.ic_wifi);
            netI.setContentDescription(wifi ? "Wi-Fi" : "No network");
        }
        netKind = eth ? 2 : wifi ? 1 : cell ? 3 : 0;
        vpnOn = vp;
        notifyStatus();
        tint(netI, (eth || wifi || cell) ? UI.TEXT : UI.DIM);
        tint(vpnI, vp ? UI.TEXT : UI.DIM);
        vpnI.setContentDescription(vp ? "VPN on" : "VPN off");
    }

    private void refreshBt() {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null) {
            tint(btI, UI.DIM);
            return;
        }
        try {
            if (!a.isEnabled()) {
                tint(btI, UI.DIM);
                btOn = false;
                notifyStatus();
                btI.setContentDescription("Bluetooth off");
                return;
            }
            boolean conn = false;
            for (int profile : new int[]{BluetoothProfile.HEADSET, BluetoothProfile.A2DP, 4 /* INPUT_DEVICE */}) {
                try {
                    if (a.getProfileConnectionState(profile) == BluetoothProfile.STATE_CONNECTED) conn = true;
                } catch (Exception ignored) {
                }
            }
            btOn = true;
            btConn = conn;
            notifyStatus();
            tint(btI, conn ? UI.TEXT : UI.TEXT); // green = device connected, white = on, grey = off
            btI.setContentDescription(conn ? "Bluetooth connected" : "Bluetooth on");
        } catch (SecurityException e) {
            tint(btI, UI.DIM);
        }
    }
}
