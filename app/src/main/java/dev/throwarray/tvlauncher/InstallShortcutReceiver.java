package dev.throwarray.tvlauncher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Parcelable;

/** Legacy com.android.launcher.action.INSTALL_SHORTCUT support. */
public class InstallShortcutReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        Intent target = i.getParcelableExtra(Intent.EXTRA_SHORTCUT_INTENT);
        if (target == null) return;
        String name = i.getStringExtra(Intent.EXTRA_SHORTCUT_NAME);
        Drawable icon = null;
        Parcelable p = i.getParcelableExtra(Intent.EXTRA_SHORTCUT_ICON);
        if (p instanceof Bitmap) {
            icon = new BitmapDrawable(c.getResources(), (Bitmap) p);
        } else {
            Parcelable rp = i.getParcelableExtra(Intent.EXTRA_SHORTCUT_ICON_RESOURCE);
            if (rp instanceof Intent.ShortcutIconResource) {
                Intent.ShortcutIconResource r = (Intent.ShortcutIconResource) rp;
                try {
                    PackageManager pm = c.getPackageManager();
                    Resources res = pm.getResourcesForApplication(r.packageName);
                    icon = res.getDrawable(res.getIdentifier(r.resourceName, null, null), null);
                } catch (Exception ignored) {
                }
            }
        }
        Apps.addLegacyShortcut(c, new Store(c), target, name, icon);
    }
}
