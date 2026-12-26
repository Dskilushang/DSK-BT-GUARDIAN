package com.diy.btguardian

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import java.util.*

class MainActivity : AppCompatActivity() {

    private val SERVICE_UUID = UUID.fromString("4fafc201-1fb5-459e-8fcc-c5c9c331914b")
    private val CHAR_COMMAND_UUID = UUID.fromString("beb5483e-36e1-4688-b7f5-ea07361b26a8")
    private val CHAR_STATUS_UUID = UUID.fromString("1c95d5e3-d8f7-413a-bf3d-7a2e5d7be87e")

    private var bluetoothGatt: BluetoothGatt? = null
    private var commandCharacteristic: BluetoothGattCharacteristic? = null

    private lateinit var tvStatus: TextView
    private lateinit var etPin: EditText
    private lateinit var tvVolumeLabel: TextView
    private lateinit var seekVolume: SeekBar
    private lateinit var switchLock: Switch
    private lateinit var switchPower: Switch

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        etPin = findViewById(R.id.etPin)
        tvVolumeLabel = findViewById(R.id.tvVolumeLabel)
        seekVolume = findViewById(R.id.seekVolume)
        switchLock = findViewById(R.id.switchLock)
        switchPower = findViewById(R.id.switchPower)

        verifierPermissions()

        findViewById<Button>(R.id.btnConnect).setOnClickListener {
            scannerEtConnecterESP32()
        }

        findViewById<Button>(R.id.btnAuth).setOnClickListener {
            val pin = etPin.text.toString()
            if (pin.length == 6) {
                envoyerCommande("PIN:$pin")
            } else {
                Toast.makeText(this, "Entrez un code PIN à 6 chiffres", Toast.LENGTH_SHORT).show()
            }
        }

        seekVolume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                tvVolumeLabel.text = "Calibrage Volume : $progress / 50"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                envoyerCommande("VOL:${seekVolume.progress}")
            }
        })

        switchLock.setOnCheckedChangeListener { _, isChecked ->
            envoyerCommande("LOCK:${if (isChecked) 1 else 0}")
        }

        switchPower.setOnCheckedChangeListener { _, isChecked ->
            envoyerCommande("PWR:${if (isChecked) 1 else 0}")
        }

        findViewById<Button>(R.id.btnScanSpeaker).setOnClickListener {
            envoyerCommande("SCAN:1")
        }
    }

    private fun verifierPermissions() {
        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        ActivityCompat.requestPermissions(this, permissions, 101)
    }

    @SuppressLint("MissingPermission")
    private fun scannerEtConnecterESP32() {
        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val scanner = bluetoothManager.adapter?.bluetoothLeScanner
        if (scanner == null) {
            tvStatus.text = "Statut : Activez le Bluetooth"
            return
        }

        tvStatus.text = "Statut : Recherche du boîtier dans un rayon de 20m..."
        scanner.startScan(object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (result.device.name == "BT-Guardian-ESP32" && result.rssi >= -85) {
                    scanner.stopScan(this)
                    runOnUiThread { tvStatus.text = "Statut : Connexion à BT-Guardian..." }
                    bluetoothGatt = result.device.connectGatt(this@MainActivity, false, gattCallback)
                }
            }
        })
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                runOnUiThread { tvStatus.text = "Statut : Connecté (Entrez le PIN)" }
                gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                runOnUiThread { tvStatus.text = "Statut : Déconnecté" }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val service = gatt.getService(SERVICE_UUID)
            commandCharacteristic = service?.getCharacteristic(CHAR_COMMAND_UUID)
            val statusChar = service?.getCharacteristic(CHAR_STATUS_UUID)
            if (statusChar != null) {
                gatt.setCharacteristicNotification(statusChar, true)
            }
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            val msg = characteristic.getStringValue(0)
            runOnUiThread {
                tvStatus.text = "Réponse Boîtier : $msg"
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun envoyerCommande(cmd: String) {
        val charac = commandCharacteristic ?: run {
            Toast.makeText(this, "Non connecté au boîtier ESP32", Toast.LENGTH_SHORT).show()
            return
        }
        charac.value = cmd.toByteArray(Charsets.UTF_8)
        bluetoothGatt?.writeCharacteristic(charac)
    }
}
