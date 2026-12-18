package com.example.smartdooremergency

import android.Manifest
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import java.util.UUID

class MainActivity : ComponentActivity() {
    private val serviceId = UUID.fromString("c501e0b4-7dc0-4b24-a08e-34f5a8234001")
    private val commandId = UUID.fromString("c501e0b4-7dc0-4b24-a08e-34f5a8234002")
    private val statusId = UUID.fromString("c501e0b4-7dc0-4b24-a08e-34f5a8234003")
    private val cccdId = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    private val adapter by lazy { getSystemService(BluetoothManager::class.java).adapter }
    private val handler = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var command: BluetoothGattCharacteristic? = null
    private var scanning = false
    private var statusText by mutableStateOf("주변 기기를 검색하세요")
    private var authorized by mutableStateOf(false)
    private var emergencyActive by mutableStateOf(false)
    private var pendingScan = false
    private var triedBonded = false
    private val connectTimeout = Runnable {
        if (gatt != null && !authorized) {
            closeGatt()
            scanNearby()
        }
    }

    private val permissionRequest = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasPermissions() && pendingScan) scan()
        else statusText = "Bluetooth 권한을 허용해주세요"
        pendingScan = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.statusBarColor = android.graphics.Color.rgb(245, 247, 251)
        @Suppress("DEPRECATION")
        window.navigationBarColor = android.graphics.Color.rgb(245, 247, 251)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF1649B9),
                background = Color(0xFFF5F7FB), surface = Color.White)) {
                Column(Modifier.fillMaxSize().padding(28.dp),
                    verticalArrangement = Arrangement.Center) {
                    Text("긴급 개방", style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold)
                    Text(statusText, Modifier.padding(top = 14.dp, bottom = 28.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = ::requestScan, modifier = Modifier.fillMaxWidth()) {
                        Text("주변 기기 탐색")
                    }
                    Button(onClick = ::openEmergency, enabled = authorized,
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD54444))) {
                        Text(if (emergencyActive) "긴급 개방 명령 다시 보내기" else "긴급 개방")
                    }
                    Text("최초 등록은 기기 버튼을 3초간 눌러 LED가 깜빡일 때 진행하세요. " +
                        "경보는 기기 버튼을 누르면 멈춥니다.",
                        Modifier.padding(top = 24.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    private fun permissions(): Array<String> = if (Build.VERSION.SDK_INT >= 31)
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun hasPermissions() = permissions().all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestScan() {
        if (hasPermissions()) scan()
        else { pendingScan = true; permissionRequest.launch(permissions()) }
    }

    private val timeout = Runnable {
        if (scanning) {
            stopScan()
            statusText = "기기를 찾지 못했습니다. 기기 전원과 거리를 확인하세요"
        }
    }

    private fun scan() {
        if (!hasPermissions()) { requestScan(); return }
        if (adapter?.isEnabled != true) { statusText = "Bluetooth를 켜주세요"; return }
        stopScan()
        closeGatt()
        try {
            val bonded = adapter?.bondedDevices?.firstOrNull { it.name == "SmartDoorESP32" }
            if (bonded != null) {
                triedBonded = true
                statusText = "등록된 SmartDoorESP32 연결 중..."
                gatt = bonded.connectGatt(this, false, gattCallback)
                handler.postDelayed(connectTimeout, 10_000)
                return
            }
        } catch (_: SecurityException) { statusText = "Bluetooth 권한을 확인하세요"; return }
        scanNearby()
    }

    private fun scanNearby() {
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) { statusText = "BLE 검색을 시작할 수 없습니다"; return }
        try {
            scanning = true
            statusText = "SmartDoorESP32 검색 중..."
            scanner.startScan(scanCallback)
            handler.postDelayed(timeout, 12_000)
        } catch (_: SecurityException) {
            scanning = false
            statusText = "Bluetooth 권한을 확인하세요"
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            runOnUiThread {
                if (!scanning || result.scanRecord?.deviceName != "SmartDoorESP32") return@runOnUiThread
                stopScan()
                statusText = "기기 연결 중..."
                try { gatt = result.device.connectGatt(this@MainActivity, false, gattCallback) }
                catch (_: SecurityException) { statusText = "Bluetooth 권한을 확인하세요" }
            }
        }
        override fun onScanFailed(errorCode: Int) = runOnUiThread {
            stopScan()
            statusText = "BLE 검색 실패 ($errorCode)"
        }
    }

    private fun stopScan() {
        if (!scanning) return
        scanning = false
        handler.removeCallbacks(timeout)
        try { adapter?.bluetoothLeScanner?.stopScan(scanCallback) }
        catch (_: SecurityException) { }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(active: BluetoothGatt, status: Int, newState: Int) {
            runOnUiThread {
                if (active !== gatt) return@runOnUiThread
                if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                    handler.removeCallbacks(connectTimeout)
                    statusText = "기기 기능 확인 중..."
                    try { active.discoverServices() } catch (_: SecurityException) { fail("연결 권한 없음") }
                } else if (triedBonded && !authorized) {
                    triedBonded = false
                    closeGatt()
                    scanNearby()
                } else fail("연결이 끊겼습니다. 다시 탐색하세요")
            }
        }

        override fun onServicesDiscovered(active: BluetoothGatt, status: Int) {
            runOnUiThread {
                if (active !== gatt) return@runOnUiThread
                val service = if (status == BluetoothGatt.GATT_SUCCESS) active.getService(serviceId) else null
                command = service?.getCharacteristic(commandId)
                val notify = service?.getCharacteristic(statusId)
                val descriptor = notify?.getDescriptor(cccdId)
                if (command == null || notify == null || descriptor == null) {
                    fail("기기 기능을 찾지 못했습니다")
                    return@runOnUiThread
                }
                try {
                    active.setCharacteristicNotification(notify, true)
                    val ok = if (Build.VERSION.SDK_INT >= 33)
                        active.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
                    else {
                        @Suppress("DEPRECATION")
                        descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        @Suppress("DEPRECATION")
                        active.writeDescriptor(descriptor)
                    }
                    if (!ok) fail("기기 알림 설정에 실패했습니다")
                } catch (_: SecurityException) { fail("연결 권한 없음") }
            }
        }

        override fun onDescriptorWrite(active: BluetoothGatt, descriptor: BluetoothGattDescriptor,
            status: Int) = runOnUiThread {
            if (active !== gatt) return@runOnUiThread
            if (status != BluetoothGatt.GATT_SUCCESS) { fail("기기 인증 실패"); return@runOnUiThread }
            statusText = "기기 인증 중... 최초 등록은 기기 버튼을 3초간 누르세요"
            write("STATUS")
        }

        override fun onCharacteristicChanged(active: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            receive(active, value)
        }
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(active: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic) { receive(active, characteristic.value) }

        override fun onCharacteristicWrite(active: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic, status: Int) = runOnUiThread {
            if (active === gatt && status != BluetoothGatt.GATT_SUCCESS)
                statusText = "명령 전송 실패 ($status). 등록 모드를 확인하세요"
        }
    }

    private fun receive(active: BluetoothGatt, value: ByteArray) {
        val message = value.toString(Charsets.UTF_8).trim()
        runOnUiThread {
            if (active !== gatt) return@runOnUiThread
            when {
                message == "AUTH:OK" -> { authorized = true; statusText = "기기 연결 완료 · 긴급 개방 가능" }
                message == "EMERGENCY:1" -> { emergencyActive = true; statusText = "긴급 개방 중 · 기기 버튼으로 경보 정지" }
                message == "EMERGENCY:0" -> {
                    if (emergencyActive) statusText = "경보가 정지되었습니다"
                    emergencyActive = false
                }
                message == "ERROR:REGISTER_FIRST" -> statusText = "기기 버튼을 3초간 눌러 등록한 뒤 다시 탐색하세요"
            }
        }
    }

    private fun openEmergency() {
        if (!authorized) { statusText = "먼저 기기를 인증하세요"; return }
        if (write("EMERGENCY_OPEN")) statusText = "긴급 개방 명령 전송 중..."
    }

    @Suppress("DEPRECATION")
    private fun write(text: String): Boolean {
        val active = gatt ?: return false
        val target = command ?: return false
        return try {
            val bytes = text.toByteArray(Charsets.UTF_8)
            if (Build.VERSION.SDK_INT >= 33)
                active.writeCharacteristic(target, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS
            else { target.value = bytes; active.writeCharacteristic(target) }
        } catch (_: SecurityException) { statusText = "Bluetooth 권한을 확인하세요"; false }
    }

    private fun fail(message: String) { closeGatt(); statusText = message }
    private fun closeGatt() {
        handler.removeCallbacks(connectTimeout)
        authorized = false
        emergencyActive = false
        command = null
        val old = gatt
        gatt = null
        if (old != null) {
            try { old.disconnect() } catch (_: SecurityException) { }
            old.close()
        }
    }

    override fun onDestroy() { stopScan(); closeGatt(); super.onDestroy() }
}
