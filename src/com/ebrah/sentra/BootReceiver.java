package com.ebrah.sentra;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Starts the GPS odometer as soon as the head unit boots. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        TripService.start(c);
        ObdService.start(c);
    }
}
