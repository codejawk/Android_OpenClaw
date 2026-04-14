package com.example.aiagent.tools

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraManager
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import android.util.Log

class SystemTool(private val context: Context) {
    private val TAG = "SystemTool"

    fun get_device_info(): String {
        val batteryStatus: Intent? = IntentFilter(Intent.ACTION_BATTERY_CHANGED).let { ifilter ->
            context.registerReceiver(null, ifilter)
        }
        val level: Int = batteryStatus?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale: Int = batteryStatus?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPct = if (level != -1 && scale != -1) (level * 100 / scale.toFloat()).toInt() else -1

        val model = Build.MODEL
        val manufacturer = Build.MANUFACTURER
        val androidVersion = Build.VERSION.RELEASE
        
        var info = "📱 Device: $manufacturer $model\n🤖 Android: $androidVersion"
        if (batteryPct != -1) info += "\n🔋 Battery: $batteryPct%"

        try {
            val storageIntent = Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(storageIntent)
            info += "\n📦 Opening storage details..."
        } catch (e: Exception) {
            Log.w(TAG, "Could not open storage settings: ${e.message}")
        }
        
        return info
    }

    fun open_storage_settings(): String {
        return try {
            val intent = Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            "Opening storage details..."
        } catch (e: Exception) {
            "Could not open storage settings."
        }
    }

    fun get_battery_level(): String {
        val batteryStatus: Intent? = IntentFilter(Intent.ACTION_BATTERY_CHANGED).let { ifilter ->
            context.registerReceiver(null, ifilter)
        }
        val level: Int = batteryStatus?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale: Int = batteryStatus?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPct = if (level != -1 && scale != -1) (level * 100 / scale.toFloat()).toInt() else -1
        
        return if (batteryPct != -1) "Your battery is at $batteryPct%." else "Could not read battery level."
    }

    fun toggle_wifi(state: String): String {
        val targetOn = state.lowercase() == "on"
        try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            if (wm.setWifiEnabled(targetOn)) {
                return "Turning WiFi $state..."
            }
        } catch (e: Exception) {
            Log.w(TAG, "Direct WiFi toggle failed: ${e.message}")
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val intent = Intent(Settings.Panel.ACTION_WIFI)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return "Opening WiFi settings to turn it $state."
        } else {
            val intent = Intent(Settings.ACTION_WIFI_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return "Opening WiFi settings."
        }
    }

    fun toggle_bluetooth(state: String): String {
        val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
            return "Opening Bluetooth settings to turn it $state."
        } catch (e: Exception) {
            return "Could not open Bluetooth settings."
        }
    }

    fun open_settings(): String {
        val intent = Intent(Settings.ACTION_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return "Opening Settings..."
    }

    fun toggle_flashlight(state: String): String {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        return try {
            val id = cm.cameraIdList.firstOrNull() ?: return "No camera found."
            cm.setTorchMode(id, state.lowercase() == "on")
            "Flashlight ${state}."
        } catch (e: Exception) { "Flashlight error: ${e.message}" }
    }
}
