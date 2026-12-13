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
                if (req == null || req.getRequestType() != LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT) {
                    Toast.makeText(this, "Shortcut request not recognised", Toast.LENGTH_LONG).show();
                } else {
                    ShortcutInfo si = req.getShortcutInfo();
                    if (si != null && req.accept()) {
                        Store st = new Store(this);
                        boolean added = Apps.addShortcut(this, st, si);
                        Toast.makeText(this, added ? "Shortcut added to " + st.landingGroup() : "Shortcut already on Home",
                                Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, "Android didn't accept the shortcut (is this the default home app?)", Toast.LENGTH_LONG).show();
                    }
                }
            }
        } catch (Exception e) {
            Toast.makeText(this, "Couldn't add shortcut: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
        finish();
    }
}
