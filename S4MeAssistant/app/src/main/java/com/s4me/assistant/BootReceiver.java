package com.s4me.assistant;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

/**
 * Riaccende il servizio all'avvio del dispositivo e dopo un aggiornamento dell'app,
 * cosi Kodi su un altro dispositivo lo trova gia attivo. Se l'utente ha premuto
 * "Ferma servizio" resta spento.
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        String a = intent == null ? null : intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(a)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)
                && !"android.intent.action.QUICKBOOT_POWERON".equals(a)) return;
        if (!c.getSharedPreferences("s4me", Context.MODE_PRIVATE).getBoolean("autostart", true)) return;
        try {
            Intent svc = new Intent(c, AssistantService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(svc);
            else c.startService(svc);
        } catch (Exception e) {
            Log.w("S4MeBoot", "avvio automatico: " + e);
        }
    }
}
