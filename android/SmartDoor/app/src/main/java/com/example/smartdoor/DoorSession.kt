package com.example.smartdoor

import android.content.Context
import java.lang.ref.WeakReference

/** One BLE connection shared by the visible screen and the connected-device service. */
object DoorSession {
    val state = SmartDoorState()
    private var manager: BleManager? = null
    private var screen = WeakReference<MainActivity>(null)
    var service: DoorConnectionService? = null
        private set

    fun manager(context: Context): BleManager {
        SafetyMonitor.start(context)
        manager?.let { return it }
        return BleManager(context.applicationContext, state,
            onReady = {
                screen.get()?.onBleReady() ?: service?.syncDeviceSettings()
            },
            onMessage = { message ->
                if (message.startsWith("DIST:")) SafetyMonitor.sample(message)
                if (message == "AUTH:OK") {
                    context.applicationContext.getSharedPreferences("smart_door_settings", Context.MODE_PRIVATE)
                        .edit().putBoolean("registeredDevice", true).apply()
                }
                screen.get()?.onBleMessage(message) ?: service?.onBackgroundMessage(message)
            },
            onRssi = { rssi ->
                screen.get()?.onBleRssi(rssi) ?: service?.onBackgroundRssi(rssi)
            },
            onLog = { message ->
                screen.get()?.onBleLog(message) ?: service?.onBackgroundLog(message)
            }
        ).also { manager = it }
    }

    fun show(activity: MainActivity) { screen = WeakReference(activity) }
    fun hide(activity: MainActivity) {
        if (screen.get() === activity) screen.clear()
    }
    fun attach(service: DoorConnectionService) { this.service = service }
    fun detach(service: DoorConnectionService) {
        if (this.service === service) this.service = null
    }
    fun hasService() = service != null
    fun isShowing() = screen.get() != null
}
