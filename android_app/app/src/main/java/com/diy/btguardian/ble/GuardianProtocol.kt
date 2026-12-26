package com.diy.btguardian.ble

import java.util.UUID

/**
 * Protocole BLE GATT partagé entre le boîtier ESP32 (bt_guardian.ino)
 * et l'application Android.
 *
 * Représentation des commandes : 1 octet d'opcode, éventuellement suivi d'un octet de donnée.
 * Réponses du firmware : chaînes ASCII notifiées sur la caractéristique STATUS.
 */
object GuardianProtocol {

    // ---------------------------------------------------------------- -- UUID
    val SERVICE_UUID: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
    val PIN_CHAR_UUID: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E")
    val COMMAND_CHAR_UUID: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E")
    val STATUS_CHAR_UUID: UUID = UUID.fromString("6E400004-B5A3-F393-E0A9-E50E24DCCA9E")

    // ------------------------------------------------------------ -- Constantes
    const val DEVICE_NAME = "BT-Guardian"
    const val DEFAULT_PIN = "123456"

    const val VOLUME_MIN = 0
    const val VOLUME_MAX = 50
    const val VOLUME_DEFAULT = 10

    const val RSSI_THRESHOLD_DBM = -80

    // --------------------------------------------------------------- -- Commandes
    const val CMD_SET_VOLUME: Int = 0x01
    const val CMD_SET_LOCK: Int = 0x02
    const val CMD_SET_POWER: Int = 0x03
    const val CMD_GET_STATUS: Int = 0x04
    const val CMD_RESCAN_SPEAKER: Int = 0x05

    // --------------------------------------------------------------- -- Statuts
    const val STATUS_AUTH_OK = "AUTH_OK"
    const val STATUS_AUTH_KO = "AUTH_KO"

    /** Construit la trame de calibrage du volume (0..50). */
    fun volumeCommand(volume: Int): ByteArray {
        val clamped = volume.coerceIn(VOLUME_MIN, VOLUME_MAX)
        return byteArrayOf(CMD_SET_VOLUME.toByte(), clamped.toByte())
    }

    /** Construit la trame de verrouillage anti-sabotage. */
    fun lockCommand(enabled: Boolean): ByteArray =
        byteArrayOf(CMD_SET_LOCK.toByte(), if (enabled) 0x01.toByte() else 0x00.toByte())

    /** Construit la trame de commande du relais d'alimentation. */
    fun powerCommand(on: Boolean): ByteArray =
        byteArrayOf(CMD_SET_POWER.toByte(), if (on) 0x01.toByte() else 0x00.toByte())

    /** Demande un relevé complet de l'état au firmware. */
    fun statusCommand(): ByteArray = byteArrayOf(CMD_GET_STATUS.toByte())

    /** Relance le balayage Bluetooth Classic de l'enceinte (20 m). */
    fun rescanCommand(): ByteArray = byteArrayOf(CMD_RESCAN_SPEAKER.toByte())

    /** Code PIN (6 chiffres ASCII). */
    fun pinCommand(pin: String): ByteArray = pin.toByteArray(Charsets.US_ASCII)

    // ------------------------------------------------------------ -- Analyse
    /**
     * État décodé à partir de la chaîne émise par le firmware, par exemple :
     * `AUTH:1;VOL:10;LOCK:1;PWR:0;RSSI:-75;SPK:EnceinteSalon`
     */
    data class GuardianStatus(
        val authenticated: Boolean = false,
        val volume: Int? = null,
        val lock: Boolean? = null,
        val power: Boolean? = null,
        val rssi: Int? = null,
        val speaker: String? = null
    )

    fun parseStatus(payload: String): GuardianStatus {
        val fields = payload.split(';')
            .mapNotNull {
                val idx = it.indexOf(':')
                if (idx <= 0) null else it.substring(0, idx).trim() to it.substring(idx + 1).trim()
            }
            .toMap()

        return GuardianStatus(
            authenticated = fields["AUTH"] == "1",
            volume = fields["VOL"]?.toIntOrNull(),
            lock = fields["LOCK"]?.let { it == "1" },
            power = fields["PWR"]?.let { it == "1" },
            rssi = fields["RSSI"]?.toIntOrNull(),
            speaker = fields["SPK"]
        )
    }
}
