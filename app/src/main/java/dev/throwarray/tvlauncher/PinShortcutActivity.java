package dev.throwarray.tvlauncher;

import android.app.Activity;
import android.content.pm.LauncherApps;
import android.content.pm.ShortcutInfo;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

/** Receives "pin this shortcut" requests from other apps (only works while we are the default home app). */
public class PinShortcutActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                LauncherApps la = (LauncherApps) getSystemService(LAUNCHER_APPS_SERVICE);
                LauncherApps.PinItemRequest req = la.getPinItemRequest(getIntent());
                if (req != null && req.getRequestType() == LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT) {
                    ShortcutInfo si = req.getShortcutInfo();
                    if (si != null && req.accept()) {
                        Store st = new Store(this);
                        Apps.addShortcut(this, st, si);
                        Toast.makeText(this, "Shortcut added to " + st.groups.get(0), Toast.LENGTH_SHORT).show();
                    }
                }
            }
        } catch (Exception e) {
            Toast.makeText(this, "Couldn't add shortcut: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
        finish();
    }
}
