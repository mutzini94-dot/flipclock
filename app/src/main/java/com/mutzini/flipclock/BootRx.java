package com.mutzini.flipclock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** After a restart or an update, start watching for the charger again. */
public class BootRx extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        ChargeService.sync(c);
    }
}
