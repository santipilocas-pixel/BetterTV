package de.bettertv.launcher;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.widget.Toast;

import java.util.List;
import java.util.Set;

/** Shared actions for an app (home screen and "All apps"). */
final class AppMenu {
    private AppMenu() {}

    static void open(Activity a, AppEntry e) {
        try {
            a.startActivity(e.launchIntent);
            new Prefs(a).setLastLaunched(e.packageName);
        } catch (ActivityNotFoundException | SecurityException ex) {
            Toast.makeText(a, "App can't be started", Toast.LENGTH_SHORT).show();
        }
    }

    /** Menu on long press of OK. {@code changed} reloads the view afterwards. */
    static void show(Activity a, Prefs prefs, AppEntry e, Runnable changed) {
        Sheet sheet = new Sheet(a, e.label);
        if (e.pinned) {
            sheet.button("Remove from home", () -> { setPinned(prefs, e.key, false); changed.run(); })
                 .button("Move left", () -> { move(prefs, e.key, -1); changed.run(); })
                 .button("Move right", () -> { move(prefs, e.key, 1); changed.run(); });
        } else {
            sheet.primary("Add to home", () -> { setPinned(prefs, e.key, true); changed.run(); });
        }
        sheet.button("Hide", () -> { hide(prefs, e.key); changed.run(); })
             .button("App info", () -> tryStart(a, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                     Uri.parse("package:" + e.packageName))))
             .button("Cancel", null)
             .show();
    }

    static void setPinned(Prefs prefs, String key, boolean pin) {
        List<String> pinned = prefs.pinned();
        pinned.remove(key);
        if (pin) pinned.add(key);
        prefs.setPinned(pinned);
    }

    static void move(Prefs prefs, String key, int delta) {
        prefs.setPinned(AppOrder.move(prefs.pinned(), key, delta));
    }

    static void hide(Prefs prefs, String key) {
        Set<String> hidden = prefs.hidden();
        hidden.add(key);
        prefs.setHidden(hidden);
        setPinned(prefs, key, false);
    }

    static boolean tryStart(Activity a, Intent intent) {
        try {
            a.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (ActivityNotFoundException | SecurityException ex) {
            return false;
        }
    }
}
