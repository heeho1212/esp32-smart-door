package com.example.smartdoor

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import java.util.ArrayDeque
import java.util.UUID
import java.time.LocalTime

class BleManager(
    private val context: Context,
    private val state: SmartDoorState,
    private val onReady: () -> Unit,
    private val onMessage: (String) -> Unit,
    private val onRssi: (Int) -> Unit,
    private val onLog: (String) -> Unit
) {
    companion object {
        private const val DEVICE_NAME = "SmartDoorESP32"
        private val SERVICE_UUID = UUID.fromString("c501e0b4-7dc0-4b24-a08e-34f5a8234001")
        private val COMMAND_UUID = UUID.fromString("c501e0b4-7dc0-4b24-a08e-34f5a8234002")
        private val STATUS_UUID = UUID.fromString("c501e0b4-7dc0-4b24-a08e-34f5a8234003")
        private val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private val handler = Handler(Looper.getMainLooper())
    private val adapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    private var scanner: BluetoothLeScanner? = null
    private var scanning = false
    private var gatt: BluetoothGatt? = null
    private var commandCharacteristic: BluetoothGattCharacteristic? = null
    private var statusCharacteristic: BluetoothGattCharacteristic? = null
    private val pendingCommands = ArrayDeque<String>()
    private var writing = false
    private var foreground = true
    private var reconnectAttempts = 0
    private var reconnectScheduled = false
    private var allowReconnect = true
    var autoReconnect = true
    var fastRssi = false

    private val scanTimeout = Runnable {
        if (scanning) {
            stopScan()
            state.connectionText = "기기를 찾을 수 없습니다"
            state.lastError = "검색 시간 초과"
            state.lastConnectFailure = "검색 시간 초과"
            onLog("기기를 찾지 못했습니다.")
            scheduleReconnect()
        }
    }

    private val rssiPoll = object : Runnable {
        override fun run() {
            val activeGatt = gatt ?: return
            if (!state.connected || !foreground) return
            if (!writing && hasPermissions()) {
                try {
                    activeGatt.readRemoteRssi()
                } catch (_: SecurityException) {
                    state.lastError = "신호 세기 읽기 권한 없음"
                }
            }
            handler.postDelayed(this, if (fastRssi) 400L else 1000L)
        }
    }

    fun connect() {
        if (scanning || gatt != null || state.connected) return
        allowReconnect = true
        reconnectAttempts = 0
        reconnectScheduled = false
        state.reconnectStatus = "기기 검색 중"
        startScan()
    }

    fun userDisconnect() {
        allowReconnect = false
        reconnectScheduled = false
        stopScan()
        closeGatt()
        state.connectionText = "기기 연결 안 됨"
        state.reconnectStatus = "사용자가 연결 해제함"
    }

    fun registerAgain() {
        // Rebuild this app's GATT subscription without deleting the phone's shared bond.
        stopScan()
        closeGatt()
        allowReconnect = true
        reconnectScheduled = false
        state.connectionText = "등록 모드의 기기에 다시 연결하고 있어요"
        connect()
    }

    fun pause() {
        foreground = false
        handler.removeCallbacks(rssiPoll)
    }

    fun resume() {
        foreground = true
        startRssiPoll()
        if (state.connected) send("STATUS")
        if (autoReconnect && allowReconnect && !state.connected && !scanning) scheduleReconnect()
    }

    fun disconnect() {
        allowReconnect = false
        reconnectScheduled = false
        handler.removeCallbacksAndMessages(null)
        stopScan()
        closeGatt()
    }

    fun send(command: String): Boolean {
        if (!state.connected || gatt == null || commandCharacteristic == null) {
            state.connectionText = "기기 연결 안 됨"
            return false
        }
        pendingCommands.addLast(command)
        writeNext()
        return true
    }

    private fun hasPermissions(): Boolean {
        val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return needed.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun startScan() {
        if (!hasPermissions()) {
            state.connectionText = "Bluetooth 권한을 확인해주세요"
            return
        }
        val enabled = try { adapter?.isEnabled == true }
            catch (_: SecurityException) { false }
        if (!enabled) {
            state.connectionText = "Bluetooth를 켜주세요"
            state.reconnectStatus = "Bluetooth OFF"
            scheduleReconnect()
            return
        }
        stopScan()
        closeGatt()
        val newScanner = try { adapter?.bluetoothLeScanner }
            catch (_: SecurityException) { null }
        if (newScanner == null) {
            state.connectionText = "기기를 찾을 수 없습니다"
            scheduleReconnect()
            return
        }
        scanner = newScanner
        scanning = true
        state.connectionText = "기기를 찾고 있습니다"
        state.reconnectStatus = "기기 검색 중"
        try {
            newScanner.startScan(scanCallback)
            handler.postDelayed(scanTimeout, 10_000L)
        } catch (_: SecurityException) {
            scanning = false
            scanner = null
            state.connectionText = "Bluetooth 권한을 확인해주세요"
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handler.post {
                if (!scanning || result.scanRecord?.deviceName != DEVICE_NAME) return@post
                stopScan()
                state.connectionText = "기기 연결 중"
                state.reconnectStatus = "연결 중"
                try {
                    gatt = result.device.connectGatt(context, false, gattCallback)
                    if (gatt == null) {
                        state.connectionText = "기기와 연결할 수 없습니다"
                        scheduleReconnect()
                    }
                } catch (_: SecurityException) {
                    state.connectionText = "Bluetooth 권한을 확인해주세요"
                }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            handler.post {
                if (!scanning) return@post
                stopScan()
                state.connectionText = "기기를 찾을 수 없습니다"
                state.lastError = "BLE 검색 오류 $errorCode"
                onLog("기기 검색 중 오류가 발생했습니다.")
                scheduleReconnect()
            }
        }
    }

    private fun stopScan() {
        if (!scanning) return
        scanning = false
        handler.removeCallbacks(scanTimeout)
        try {
            scanner?.stopScan(scanCallback)
        } catch (_: SecurityException) {
            // 실행 도중 권한이 철회된 경우에도 종료한다.
        }
        scanner = null
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(deviceGatt: BluetoothGatt, status: Int, newState: Int) {
            handler.post {
                if (deviceGatt !== gatt) return@post
                if (status == BluetoothGatt.GATT_SUCCESS &&
                    newState == BluetoothProfile.STATE_CONNECTED) {
                    state.connectionText = "기기 연결 중"
                    try {
                        if (!deviceGatt.discoverServices()) fail("서비스를 찾을 수 없습니다")
                    } catch (_: SecurityException) {
                        fail("Bluetooth 권한을 확인해주세요")
                    }
                } else {
                    val wasConnected = state.connected
                    closeGatt()
                    state.connectionText = if (wasConnected) "기기 연결이 끊겼습니다"
                        else "기기와 연결할 수 없습니다"
                    state.lastError = "연결 상태 코드 $status"
                    state.lastConnectFailure = "연결 상태 코드 $status"
                    onLog(if (wasConnected) "기기 연결이 끊겼습니다." else "기기 연결에 실패했습니다.")
                    scheduleReconnect()
                }
            }
        }

        override fun onServicesDiscovered(deviceGatt: BluetoothGatt, status: Int) {
            handler.post {
                if (deviceGatt !== gatt) return@post
                val service = if (status == BluetoothGatt.GATT_SUCCESS)
                    deviceGatt.getService(SERVICE_UUID) else null
                val command = service?.getCharacteristic(COMMAND_UUID)
                val statusChar = service?.getCharacteristic(STATUS_UUID)
                if (command == null || statusChar == null ||
                    command.properties and BluetoothGattCharacteristic.PROPERTY_WRITE == 0 ||
                    statusChar.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY == 0) {
                    fail("기기 기능을 찾을 수 없습니다")
                    return@post
                }
                commandCharacteristic = command
                statusCharacteristic = statusChar
                val descriptor = statusChar.getDescriptor(CCCD_UUID)
                if (descriptor == null) {
                    fail("상태 알림을 설정할 수 없습니다")
                    return@post
                }
                try {
                    if (!deviceGatt.setCharacteristicNotification(statusChar, true) ||
                        !writeNotifyDescriptor(deviceGatt, descriptor)) {
                        fail("상태 알림을 설정할 수 없습니다")
                    }
                } catch (_: SecurityException) {
                    fail("Bluetooth 권한을 확인해주세요")
                }
            }
        }

        override fun onDescriptorWrite(
            deviceGatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int
        ) {
            handler.post {
                if (deviceGatt !== gatt) return@post
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    fail("상태 알림을 설정할 수 없습니다")
                    return@post
                }
                state.connected = true
                state.authorized = false
                state.connectionText = "기기 인증 중 · 최초 등록은 기기 버튼을 3초간 누르세요"
                state.reconnectStatus = "연결됨"
                state.lastConnectedAt = LocalTime.now().toString().take(8)
                state.lastError = "없음"
                reconnectAttempts = 0
                onLog("기기가 연결되었습니다.")
                send("STATUS")
                startRssiPoll()
            }
        }

        override fun onCharacteristicChanged(
            deviceGatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray
        ) {
            if (characteristic.uuid == STATUS_UUID) receive(deviceGatt, value)
        }

        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(
            deviceGatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic
        ) {
            if (characteristic.uuid == STATUS_UUID) receive(deviceGatt, characteristic.value)
        }

        override fun onCharacteristicWrite(
            deviceGatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int
        ) {
            handler.post {
                if (deviceGatt !== gatt) return@post
                writing = false
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    state.lastError = "명령 전송 오류 $status"
                    if (status == BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION ||
                        status == BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION) {
                        state.connectionText = "기기 버튼을 3초간 눌러 등록 모드를 켜주세요"
                        state.authorized = false
                        pendingCommands.clear()
                    }
                    onLog("기기가 명령에 응답하지 않았습니다.")
                }
                writeNext()
            }
        }

        override fun onReadRemoteRssi(deviceGatt: BluetoothGatt, rssi: Int, status: Int) {
            handler.post {
                if (deviceGatt !== gatt || status != BluetoothGatt.GATT_SUCCESS) return@post
                state.rssi = rssi
                onRssi(rssi)
            }
        }
    }

    private fun receive(deviceGatt: BluetoothGatt, bytes: ByteArray) {
        val message = bytes.toString(Charsets.UTF_8).trim()
        handler.post {
            if (deviceGatt === gatt && message.isNotEmpty()) {
                if (message == "AUTH:OK") {
                    val firstAuthentication = !state.authorized
                    state.authorized = true
                    state.connectionText = "사용 준비 완료"
                    if (firstAuthentication) onReady()
                } else if (message == "ERROR:REGISTER_FIRST") {
                    state.authorized = false
                    state.connectionText = "기기 버튼을 3초간 누른 뒤 재등록하세요"
                    pendingCommands.clear()
                }
                onMessage(message)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun writeNotifyDescriptor(
        deviceGatt: BluetoothGatt, descriptor: BluetoothGattDescriptor
    ): Boolean {
        val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            deviceGatt.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
        } else {
            descriptor.value = value
            deviceGatt.writeDescriptor(descriptor)
        }
    }

    @Suppress("DEPRECATION")
    private fun writeNext() {
        val deviceGatt = gatt ?: return
        val characteristic = commandCharacteristic ?: return
        if (writing) return
        val command = pendingCommands.pollFirst() ?: return
        try {
            writing = true
            state.lastCommand = command
            val bytes = command.toByteArray(Charsets.UTF_8)
            val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                deviceGatt.writeCharacteristic(
                    characteristic, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                ) == BluetoothStatusCodes.SUCCESS
            } else {
                characteristic.value = bytes
                deviceGatt.writeCharacteristic(characteristic)
            }
            if (!started) {
                writing = false
                state.lastError = "명령 전송 시작 실패"
                onLog("기기에 명령을 보내지 못했습니다.")
                handler.post { writeNext() }
            }
        } catch (_: SecurityException) {
            writing = false
            pendingCommands.clear()
            state.lastError = "Bluetooth 권한 없음"
        }
    }

    private fun startRssiPoll() {
        handler.removeCallbacks(rssiPoll)
        if (state.connected && foreground) handler.post(rssiPoll)
    }

    private fun fail(message: String) {
        closeGatt()
        state.connectionText = message
        state.lastError = message
        state.lastConnectFailure = message
        state.reconnectStatus = "연결 실패"
        onLog(message)
        scheduleReconnect()
    }

    private fun scheduleReconnect() {
        if (!allowReconnect || !autoReconnect || !foreground || reconnectScheduled) return
        reconnectScheduled = true
        reconnectAttempts++
        state.reconnectCount = reconnectAttempts
        if (state.connectionText != "Bluetooth를 켜주세요")
            state.reconnectStatus = "재연결 대기"
        val delayMs = when (reconnectAttempts) { 1 -> 1000L; 2 -> 2000L; else -> 5000L }
        handler.postDelayed({
            reconnectScheduled = false
            if (allowReconnect && autoReconnect && foreground && !state.connected && !scanning && gatt == null)
                startScan()
        }, delayMs)
    }

    private fun closeGatt() {
        handler.removeCallbacks(rssiPoll)
        pendingCommands.clear()
        writing = false
        commandCharacteristic = null
        statusCharacteristic = null
        state.connected = false
        state.authorized = false
        state.isOpen = false
        state.moving = false
        state.rssi = null
        state.averageRssi = null
        state.currentAngle = null
        state.targetAngle = null
        val oldGatt = gatt
        gatt = null
        if (oldGatt != null) {
            try { oldGatt.disconnect() } catch (_: SecurityException) { }
            oldGatt.close()
        }
    }
}
