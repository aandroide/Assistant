package com.s4me.assistant;

import android.app.UiModeManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.provider.Settings;

/** Informazioni sul tipo di dispositivo. */
public class Device {

    /**
     * True su Fire TV, Android TV e box Android collegati al televisore.
     * Su questi dispositivi non c'e' una batteria da gestire.
     */
    public static boolean isTv(Context c) {
        try {
            UiModeManager um = (UiModeManager) c.getSystemService(Context.UI_MODE_SERVICE);
            if (um != null && um.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION) return true;
        } catch (Exception ignored) {
        }
        PackageManager pm = c.getPackageManager();
        return pm.hasSystemFeature("amazon.hardware.fire_tv")
                || pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
                || pm.hasSystemFeature("android.software.leanback_only");
    }

    /**
     * True se l'app puo portarsi in primo piano da sola, quando Kodi su un altro dispositivo
     * lo chiede. Da Android 10 serve il permesso "Mostra sopra altre app".
     */
    public static boolean canOpenFromBackground(Context c) {
        if (Build.VERSION.SDK_INT < 29) return true;
        try {
            return Settings.canDrawOverlays(c);
        } catch (Exception e) {
            return false;
        }
    }

    /** Numero principale della versione di Chromium della WebView (es. 126), 0 se non si legge. */
    public static int webViewMajor() {
        String v = WebHolder.webViewVersion();
        try {
            int dot = v.indexOf('.');
            return Integer.parseInt(dot > 0 ? v.substring(0, dot) : v);
        } catch (Exception e) {
            return 0;
        }
    }
}
