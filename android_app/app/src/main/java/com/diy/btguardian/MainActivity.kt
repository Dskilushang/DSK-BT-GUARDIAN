package com.diy.btguardian

import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.diy.btguardian.ble.ConnectionState
import com.diy.btguardian.ble.GuardianBleManager
import com.diy.btguardian.ble.GuardianListener
import com.diy.btguardian.ble.GuardianProtocol

/**
 * Écran principal de BT-Guardian.
 *
 * Fonctionnalités (cahier des charges technique) :
 *  - scan et connexion BLE au boîtier ESP32 (rayon 20 m),
 *  - authentification par code PIN à 6 chiffres,
 *  - calibrage du volume (0/50 à 50/50, défaut 10/50),
 *  - verrouillage anti-sabotage du volume,
 *  - commande du relais d'alimentation de l'enceinte,
 *  - relance du balayage de l'enceinte.
 */
class MainActivity : AppCompatActivity(), GuardianListener {

    private lateinit var tvStatus: TextView
    private lateinit var btnConnect: Button
    private lateinit var etPin: EditText
    private lateinit var btnAuth: Button
    private lateinit var tvVolumeLabel: TextView
    private lateinit var seekVolume: SeekBar
    private lateinit var switchLock: Switch
    private lateinit var switchPower: Switch
    private lateinit var btnScanSpeaker: Button

    private lateinit var ble: GuardianBleManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var volumeSendRunnable: Runnable? = null

    /** Évite les renvois de commandes quand l'UI est rafraîchie depuis le firmware. */
    private var suppressSwitchEvents = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants.values.all { it }
        setStatus(
            if (granted) "Permissions Bluetooth accordées."
            else "Permissions Bluetooth/manque refusées."
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        ble = GuardianBleManager(applicationContext, this)
        requestPermissionsIfNeeded()
        wireControls()

        updateVolumeLabel(GuardianProtocol.VOLUME_DEFAULT)
        setStatus("Statut : Déconnecté")
    }

    override fun onDestroy() {
        volumeSendRunnable?.let { mainHandler.removeCallbacks(it) }
        ble.disconnect()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- -- Vue
    private fun bindViews() {
        tvStatus = findViewById(R.id.tvStatus)
        btnConnect = findViewById(R.id.btnConnect)
        etPin = findViewById(R.id.etPin)
        btnAuth = findViewById(R.id.btnAuth)
        tvVolumeLabel = findViewById(R.id.tvVolumeLabel)
        seekVolume = findViewById(R.id.seekVolume)
        switchLock = findViewById(R.id.switchLock)
        switchPower = findViewById(R.id.switchPower)
        btnScanSpeaker = findViewById(R.id.btnScanSpeaker)
    }

    private fun wireControls() {
        btnConnect.setOnClickListener { ble.scanAndConnect() }

        btnAuth.setOnClickListener {
            val pin = etPin.text.toString().trim()
            when {
                pin.length != 6 || pin.any { !it.isDigit() } ->
                    setStatus("Code PIN invalide : 6 chiffres requis.")
                !ble.isConnected ->
                    setStatus("Boîtier non connecté. Lancez le balayage.")
                else -> {
                    setStatus("Authentification…")
                    ble.authenticate(pin)
                }
            }
        }

        seekVolume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                updateVolumeLabel(progress)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val volume = seekVolume.progress
                volumeSendRunnable?.let { mainHandler.removeCallbacks(it) }
                val send = Runnable { ble.setVolume(volume) }
                volumeSendRunnable = send
                mainHandler.postDelayed(send, 120L)
            }
        })

        switchLock.setOnCheckedChangeListener { _, isChecked ->
            if (!suppressSwitchEvents) ble.setLock(isChecked)
        }

        switchPower.setOnCheckedChangeListener { _, isChecked ->
            if (!suppressSwitchEvents) ble.setPower(isChecked)
        }

        btnScanSpeaker.setOnClickListener {
            ble.requestStatus()
            ble.rescanSpeaker()
            setStatus("Relance du balayage de l'enceinte (20 m)…")
        }
    }

    private fun updateVolumeLabel(volume: Int) {
        tvVolumeLabel.text = "Calibrage Volume : $volume / 50"
    }

    private fun setStatus(text: String) {
        tvStatus.text = text
    }

    // --------------------------------------------------------- -- Permissions
    private fun requestPermissionsIfNeeded() {
        val missing = ble.requiredPermissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    // -------------------------------------------------------- -- GuardianListener
    override fun onStateChange(state: ConnectionState) {
        setStatus(
            when (state) {
                ConnectionState.DISCONNECTED -> "Statut : Déconnecté"
                ConnectionState.SCANNING -> "Statut : Balayage BLE (20 m)…"
                ConnectionState.CONNECTING -> "Statut : Connexion au boîtier…"
                ConnectionState.CONNECTED -> "Statut : Connecté — saisissez le PIN"
                ConnectionState.AUTHENTICATED -> "Statut : Connecté et authentifié"
            }
        )
    }

    override fun onAuthenticated(ok: Boolean) {
        if (ok) {
            setStatus("Authentification réussie.")
            ble.requestStatus()
        } else {
            setStatus("Code PIN incorrect.")
            Toast.makeText(this, "Code PIN incorrect", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onStatus(payload: String) {
        val status = GuardianProtocol.parseStatus(payload)

        val detail = buildString {
            append("Statut : ")
            append(if (status.authenticated) "Authentifié" else "Non authentifié")
            status.volume?.let { append(" · Volume ").append(it).append("/50") }
            status.lock?.let { append(" · Verrouillage ").append(if (it) "ON" else "OFF") }
            status.power?.let { append(" · Alimentation ").append(if (it) "ON" else "OFF") }
            status.rssi?.let { append(" · RSSI ").append(it).append(" dBm") }
            status.speaker?.let { append(" · Enceinte ").append(it) }
        }
        setStatus(detail)

        // Reflète l'état du boîtier sans renvoyer de commande en boucle.
        suppressSwitchEvents = true
        status.volume?.let {
            if (it != seekVolume.progress) {
                seekVolume.progress = it
                updateVolumeLabel(it)
            }
        }
        status.lock?.let { if (switchLock.isChecked != it) switchLock.isChecked = it }
        status.power?.let { if (switchPower.isChecked != it) switchPower.isChecked = it }
        suppressSwitchEvents = false
    }

    override fun onSpeakerRssi(rssi: Int) {
        setStatus("Boîtier détecté — RSSI $rssi dBm")
    }

    override fun onError(message: String) {
        setStatus("Erreur : $message")
    }
}
