package com.diy.btguardian.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** États de la liaison entre le téléphone et le boîtier ESP32. */
enum class ConnectionState {
    DISCONNECTED,
    SCANNING,
    CONNECTING,
    CONNECTED,
    AUTHENTICATED
}

/** Callbacks exposés à l'interface utilisateur (toujours sur le thread principal). */
interface GuardianListener {
    fun onStateChange(state: ConnectionState) {}
    fun onAuthenticated(ok: Boolean) {}
    fun onStatus(payload: String) {}
    fun onSpeakerRssi(rssi: Int) {}
    fun onError(message: String) {}
}

/**
 * Gère le balayage BLE, la connexion GATT au boîtier BT-Guardian
 * et l'envoi des commandes (volume, verrouillage, relais, PIN).
 *
 * Le boîtier est identifié par son nom ("BT-Guardian") ou par la UUID de service
 * qu'il publie dans sa publicité BLE.
 */
class GuardianBleManager(
    private val context: Context,
    private val listener: GuardianListener
) {

    companion object {
        private const val TAG = "GuardianBle"
        private const val CLIENT_CONFIG_UUID = "00002902-0000-1000-8000-00805f9b34fb"
        private const val SCAN_TIMEOUT_MS = 12_000L
    }

    private val handler = Handler(Looper.getMainLooper())

    private val bluetoothManager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? = bluetoothManager?.adapter

    private var gatt: BluetoothGatt? = null
    private var pinCharacteristic: BluetoothGattCharacteristic? = null
    private var commandCharacteristic: BluetoothGattCharacteristic? = null
    private var statusCharacteristic: BluetoothGattCharacteristic? = null

    private var scanCallback: ScanCallback? = null
    private val scanning = AtomicBoolean(false)

    @Volatile
    var isAuthenticated: Boolean = false
        private set

    @Volatile
    var lastRssi: Int? = null
        private set

    @Volatile
    var connectedDeviceName: String? = null
        private set

    // ------------------------------------------------------------- -- Permissions
    fun hasRequiredPermissions(): Boolean = requiredPermissions().all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    fun requiredPermissions(): List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                android.Manifest.permission.BLUETOOTH_SCAN,
                android.Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            listOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
        }

    // ------------------------------------------------------------------ -- Scan
    @SuppressLint("MissingPermission")
    fun scanAndConnect(timeoutMs: Long = SCAN_TIMEOUT_MS) {
        val adapter = btAdapter()
        if (adapter == null || !adapter.isEnabled) {
            listener.onError("Bluetooth désactivé sur le téléphone")
            return
        }
        if (!hasRequiredPermissions()) {
            listener.onError("Permissions Bluetooth non accordées")
            return
        }

        disconnect()
        updateState(ConnectionState.SCANNING)

        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            listener.onError("Scanner BLE indisponible")
            updateState(ConnectionState.DISCONNECTED)
            return
        }

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device: BluetoothDevice = result.device
                val advertised = result.scanRecord?.serviceUuids.orEmpty()
                val name = device.name ?: result.scanRecord?.deviceName
                val matchesService = advertised.any { it.uuid == GuardianProtocol.SERVICE_UUID }
                val matchesName = name?.startsWith(GuardianProtocol.DEVICE_NAME) == true

                if (matchesService || matchesName) {
                    lastRssi = result.rssi
                    listener.onSpeakerRssi(result.rssi)
                    stopScan()
                    connect(device)
                }
            }

            override fun onScanFailed(errorCode: Int) {
                scanning.set(false)
                updateState(ConnectionState.DISCONNECTED)
                listener.onError("Échec du balayage BLE (code $errorCode)")
            }
        }

        scanCallback = callback
        scanning.set(true)
        try {
            val filters = listOf(
                ScanFilter.Builder()
                    .setServiceUuid(ParcelUuid(GuardianProtocol.SERVICE_UUID))
                    .build()
            )
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            scanner.startScan(filters, settings, callback)
        } catch (e: SecurityException) {
            Log.e(TAG, "startScan: permission manquante", e)
            scanning.set(false)
            listener.onError("Permissions Bluetooth non accordées")
            updateState(ConnectionState.DISCONNECTED)
            return
        } catch (e: IllegalStateException) {
            Log.e(TAG, "startScan: Bluetooth indisponible", e)
            scanning.set(false)
            listener.onError("Bluetooth indisponible")
            updateState(ConnectionState.DISCONNECTED)
            return
        }

        handler.postDelayed({
            if (scanning.get()) {
                stopScan()
                listener.onError("Aucun boîtier BT-Guardian détecté dans le rayon de 20 m")
                updateState(ConnectionState.DISCONNECTED)
            }
        }, timeoutMs)
    }

    @SuppressLint("MissingPermission")
    private fun stopScan() {
        if (!scanning.getAndSet(false)) return
        val callback = scanCallback ?: return
        try {
            btAdapter()?.bluetoothLeScanner?.stopScan(callback)
        } catch (e: Exception) {
            Log.w(TAG, "stopScan impossible: ${e.message}")
        }
        scanCallback = null
    }

    // -------------------------------------------------------------- -- Connexion
    @SuppressLint("MissingPermission")
    private fun connect(device: BluetoothDevice) {
        updateState(ConnectionState.CONNECTING)
        gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    private val gattCallback = object : BluetoothGattCallback() {

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    connectedDeviceName = g.device.name
                    g.discoverServices()
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    isAuthenticated = false
                    cleanupGatt()
                    updateState(ConnectionState.DISCONNECTED)
                    listener.onError("Boîtier déconnecté")
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                listener.onError("Découverte des services GATT échouée")
                return
            }
            val service = g.getService(GuardianProtocol.SERVICE_UUID)
            if (service == null) {
                listener.onError("Service BT-Guardian introuvable sur le boîtier")
                return
            }

            pinCharacteristic = service.getCharacteristic(GuardianProtocol.PIN_CHAR_UUID)
            commandCharacteristic = service.getCharacteristic(GuardianProtocol.COMMAND_CHAR_UUID)
            statusCharacteristic = service.getCharacteristic(GuardianProtocol.STATUS_CHAR_UUID)

            if (pinCharacteristic == null || commandCharacteristic == null || statusCharacteristic == null) {
                listener.onError("Caractéristiques BLE incomplètes sur le boîtier")
                return
            }

            enableNotifications(g, statusCharacteristic)
            updateState(ConnectionState.CONNECTED)
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (characteristic.uuid == GuardianProtocol.STATUS_CHAR_UUID) {
                handleStatus(String(value, Charsets.UTF_8))
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun enableNotifications(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic?) {
        if (characteristic == null) return
        g.setCharacteristicNotification(characteristic, true)
        val descriptor: BluetoothGattDescriptor? =
            characteristic.getDescriptor(UUID.fromString(CLIENT_CONFIG_UUID))
        if (descriptor != null) {
            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            g.writeDescriptor(descriptor)
        }
    }

    // ------------------------------------------------------------------ -- PIN
    /**
     * Authentification auprès du boîtier. Le résultat arrive de manière asynchrone
     * via [GuardianListener.onAuthenticated] / [GuardianListener.onStatus].
     */
    fun authenticate(pin: String): Boolean =
        write(pinCharacteristic, GuardianProtocol.pinCommand(pin))

    val isConnected: Boolean
        get() = gatt != null

    // -------------------------------------------------------------- -- Commandes
    fun setVolume(volume: Int): Boolean =
        if (requireAuthentication()) write(commandCharacteristic, GuardianProtocol.volumeCommand(volume))
        else false

    fun setLock(enabled: Boolean): Boolean =
        if (requireAuthentication()) write(commandCharacteristic, GuardianProtocol.lockCommand(enabled))
        else false

    fun setPower(on: Boolean): Boolean =
        if (requireAuthentication()) write(commandCharacteristic, GuardianProtocol.powerCommand(on))
        else false

    fun requestStatus(): Boolean =
        write(commandCharacteristic, GuardianProtocol.statusCommand())

    fun rescanSpeaker(): Boolean =
        if (requireAuthentication()) write(commandCharacteristic, GuardianProtocol.rescanCommand())
        else false

    private fun requireAuthentication(): Boolean {
        if (!isAuthenticated) {
            listener.onError("Veuillez saisir le code PIN administrateur")
            return false
        }
        return true
    }

    @SuppressLint("MissingPermission")
    private fun write(characteristic: BluetoothGattCharacteristic?, value: ByteArray): Boolean {
        val g = gatt ?: return false
        if (characteristic == null) return false
        return try {
            characteristic.value = value
            g.writeCharacteristic(characteristic)
        } catch (e: SecurityException) {
            Log.e(TAG, "write refusé: ${e.message}")
            false
        }
    }

    // ------------------------------------------------------------------ -- Arrêt
    fun disconnect() {
        stopScan()
        cleanupGatt()
        updateState(ConnectionState.DISCONNECTED)
    }

    @SuppressLint("MissingPermission")
    private fun cleanupGatt() {
        gatt?.let {
            try {
                it.close()
            } catch (e: Exception) {
                Log.w(TAG, "close() GATT: ${e.message}")
            }
        }
        gatt = null
        isAuthenticated = false
        pinCharacteristic = null
        commandCharacteristic = null
        statusCharacteristic = null
        connectedDeviceName = null
    }

    // ---------------------------------------------------------------- -- Util
    private fun btAdapter(): BluetoothAdapter? = adapter

    private fun handleStatus(payload: String) {
        val text = payload.trim()
        Log.d(TAG, "status: $text")
        listener.onStatus(text)

        when {
            text.contains(GuardianProtocol.STATUS_AUTH_OK) -> {
                isAuthenticated = true
                updateState(ConnectionState.AUTHENTICATED)
            }
            text.contains(GuardianProtocol.STATUS_AUTH_KO) -> {
                isAuthenticated = false
                listener.onAuthenticated(false)
            }
            else -> {
                GuardianProtocol.parseStatus(text).rssi?.let { lastRssi = it }
            }
        }
    }

    private fun updateState(state: ConnectionState) {
        handler.post { listener.onStateChange(state) }
    }
}
