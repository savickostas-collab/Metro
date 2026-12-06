package com.kosta.clamshell

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.telephony.TelephonyManager
import android.text.format.DateFormat
import java.util.Date
import java.util.Locale

/** Clock, battery and network state for the status bar and hinge lights. */
/** Anything that shows the clock, battery and network (the console screens, the Plaza). */
interface StatusTarget {
    fun setStatus(time: String, dShort: String, dLong: String, batt: Int, chg: Boolean, netKind: Int, level: Int)
}

class StatusSource(private val ctx: Context, private val target: StatusTarget) {
    private val main = Handler(Looper.getMainLooper())
    private var battery = 100
    private var charging = false
    private var net = ConsoleView.NET_NONE
    private var netLevel = 0
    private var started = false

    /** Extra work to do on every status refresh (e.g. notification count). */
    var onPush: (() -> Unit)? = null

    val batteryPercent get() = battery
    val isCharging get() = charging

    fun start() {
        if (started) return
        started = true
        ctx.registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { readBattery(it) }
        ctx.registerReceiver(timeReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        })
        runCatching { ctx.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(netCallback, main) }
        push()
    }

    fun stop() {
        if (!started) return
        started = false
        runCatching { ctx.unregisterReceiver(batteryReceiver) }
        runCatching { ctx.unregisterReceiver(timeReceiver) }
        runCatching { ctx.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(netCallback) }
    }

    fun push() {
        val now = Date()
        val loc = Locale.getDefault()
        val time = DateFormat.format(if (DateFormat.is24HourFormat(ctx)) "HH:mm" else "h:mm", now).toString()
        val dShort = DateFormat.format(DateFormat.getBestDateTimePattern(loc, "ddMM") + " (EEE)", now).toString()
        val dLong = DateFormat.format(DateFormat.getBestDateTimePattern(loc, "EEEEdMMMM"), now).toString()
        if (net == ConsoleView.NET_CELL) netLevel = cellLevel()
        target.setStatus(time, dShort, dLong, battery, charging, net, netLevel)
        onPush?.invoke()
    }

    private fun cellLevel(): Int = runCatching {
        ctx.getSystemService(TelephonyManager::class.java)?.signalStrength?.level ?: 0
    }.getOrDefault(0)

    private fun readBattery(i: Intent) {
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level >= 0 && scale > 0) battery = level * 100 / scale
        val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        charging = st == BatteryManager.BATTERY_STATUS_CHARGING
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { readBattery(i); push() }
    }

    private val timeReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = push()
    }

    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                net = ConsoleView.NET_WIFI
                val rssi = caps.signalStrength
                netLevel = if (rssi == NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED) 3 else {
                    val wm = ctx.getSystemService(WifiManager::class.java)
                    val max = wm.maxSignalLevel.coerceAtLeast(1)
                    (wm.calculateSignalLevel(rssi) * 3 + max / 2) / max
                }
            } else {
                net = ConsoleView.NET_CELL; netLevel = cellLevel()
            }
            push()
        }
        override fun onLost(network: Network) { net = ConsoleView.NET_NONE; netLevel = 0; push() }
    }
}
