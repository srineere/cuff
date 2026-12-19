package com.srineere.airbridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.srineere.airbridge.band.BandResult

/**
 * Debug only. Runs the band's read-only resource probe and logs the answer:
 *
 *     adb shell am broadcast -n com.srineere.cuff.dev/com.srineere.airbridge.BandProbeReceiver
 *
 * then `adb logcat -s AirProbe`. GETs from a fixed list; nothing is written.
 * Add `--es what settings` for the settings sweep instead, which asks the
 * band for every one-byte selector and changes none of them.
 */
class BandProbeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Not goAsync: a settings sweep outlasts a receiver's minute. The
        // relay's foreground service keeps the process alive meanwhile.
        val probe: (Context, BandResult) -> Unit =
            if (intent.getStringExtra("what") == "settings") Band::probeSettings else Band::probeResources
        probe(context.applicationContext, object : BandResult {
            override fun success(result: Any?) {
                Log.i(TAG, "probe $result")
            }
            override fun error(code: String, message: String?, details: Any?) {
                Log.w(TAG, "probe failed $code $message")
            }
        })
    }

    private companion object { const val TAG = "AirProbe" }
}
