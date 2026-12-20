package com.fm.files;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** the system bubble (eagle long press) was closed: its notification must not stay in the shade */
public class FloatDismissReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) { FloatKit.dropNotification(c); }
}
