/*
 * BT-Guardian — Firmware ESP32 (boîtier anti-sabotage d'enceinte Bluetooth)
 * ---------------------------------------------------------------------------
 * Carte        : ESP32-WROOM-32 (Bluetooth Classic A2DP/AVRCP + BLE 4.2)
 * Relais       : GPIO 26 -> IN (relais 5V optocouplé, 1 canal)
 * Câblage      : VIN/5V -> VCC, GND -> GND, enceinte -> COM + NO
 *
 * Bibliothèques requises (Arduino Library Manager / PlatformIO) :
 *   - ESP32-A2DP  (Phil Schatzmann) : A2DP source + AVRCP
 *   - Bluetooth Arduino (BLE) : incluse dans le cœur ESP32
 *
 * Fonctionnalités (voir docs/Cahier_des_Charges_Technique.md) :
 *   1. Scan Bluetooth Classic filtré RSSI >= -80 dBm (environ 20 m).
 *   2. Liaison A2DP/AVRCP exclusive avec l'enceinte (flux de silence maintenu).
 *   3. Verrouillage du volume : réapplication périodique du calibrage (0..50).
 *   4. Serveur GATT BLE : PIN administrateur, volume, verrou, relais, statut.
 *
 * Auteur : projet DSK-BT-GUARDIAN
 */

#include <Arduino.h>

#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEUtils.h>
#include <BLE2902.h>

#include <esp_bt.h>
#include <esp_gap_bt_api.h>
#include <esp_avrc_api.h>
#include <Preferences.h>

#include "BluetoothA2DPSource.h"

// ===========================================================================
// 1. Configuration
// ===========================================================================

// --- Relais d'alimentation de l'enceinte (GPIO 26)
#define RELAY_PIN           26
// Module relais optocouplé courant : actif à l'état BAS.
#define RELAY_ACTIVE_LEVEL  LOW

// --- Sécurité
#define PIN_CODE            "123456"   // modifiable : code PIN administrateur

// --- Volume calibré (0..50)
#define VOLUME_DEFAULT      10
#define VOLUME_MIN          0
#define VOLUME_MAX          50
#define ENFORCE_INTERVAL_MS 2000       // réapplication anti-sabotage toutes les 2 s

// --- Détection de proximité (environ 20 m en champ libre)
#define RSSI_THRESHOLD_DBm  (-80)

// --- Nom du boîtier diffusé en BLE
#define BLE_NAME            "BT-Guardian"

// --- UUID BLE (DOIVENT rester identiques côté application Android)
#define SERVICE_UUID        "6E400001-B5A3-F393-E0A9-E50E24DCCA9E"
#define PIN_CHAR_UUID       "6E400002-B5A3-F393-E0A9-E50E24DCCA9E"
#define COMMAND_CHAR_UUID   "6E400003-B5A3-F393-E0A9-E50E24DCCA9E"
#define STATUS_CHAR_UUID    "6E400004-B5A3-F393-E0A9-E50E24DCCA9E"

// --- Opcode des commandes (1er octet écrit sur COMMAND_CHAR_UUID)
#define CMD_SET_VOLUME      0x01
#define CMD_SET_LOCK        0x02
#define CMD_SET_POWER       0x03
#define CMD_GET_STATUS      0x04
#define CMD_RESCAN_SPEAKER  0x05

// --- Longueurs / divers
#define SPEAKER_NAME_MAX    64

// ===========================================================================
// 2. État global
// ===========================================================================

static BLECharacteristic *pPinChar    = nullptr;
static BLECharacteristic *pCmdChar    = nullptr;
static BLECharacteristic *pStatusChar = nullptr;
static bool deviceConnected = false;
static bool authenticated   = false;

static uint8_t calibratedVolume = VOLUME_DEFAULT;
static bool    lockEnabled      = true;
static bool    powerOn          = false;

static char    speakerName[SPEAKER_NAME_MAX] = {0};
static int     speakerRssi = 0;
static bool    speakerFound = false;
static uint32_t sabotageAttempts = 0;
static uint32_t lastEnforceMs = 0;

// ===========================================================================
// 2.1 Persistance de l'état (NVS — survit au redémarrage)
// ===========================================================================

static Preferences preferences;

static void loadState() {
  preferences.begin("btguardian", false);
  calibratedVolume = (uint8_t)preferences.getUInt("volume", VOLUME_DEFAULT);
  lockEnabled      = preferences.getBool("lock", true);
  powerOn          = preferences.getBool("power", false);
  preferences.end();
  Serial.printf("[NVS] État restauré : volume=%d verrou=%s alimentation=%s\n",
                (int)calibratedVolume,
                lockEnabled ? "ON" : "OFF",
                powerOn ? "ON" : "OFF");
}

static void saveState() {
  preferences.begin("btguardian", false);
  preferences.putUInt("volume", calibratedVolume);
  preferences.putBool("lock", lockEnabled);
  preferences.putBool("power", powerOn);
  preferences.end();
}

// Déclarations anticipées (utilisées par les callbacks définis plus bas).
static String buildStatus();
static void notifyStatus(const String &text);
static void rescanSpeaker();

// ===========================================================================
// 3. A2DP / AVRCP — liaison exclusive avec l'enceinte
// ===========================================================================

static BluetoothA2DPSource a2dpSource;

/**
 * Flux audio de silence.
 * Objectif : maintenir la liaison A2DP active en permanence afin d'empêcher
 * le détournement de l'enceinte par un autre téléphone (lien exclusif).
 */
static int32_t provideSilence(Frame *frames, int32_t count) {
  for (int32_t i = 0; i < count; i++) {
    frames[i].channel1 = 0;
    frames[i].channel2 = 0;
  }
  return count;
}

/** Conversion volume applicatif (0..50) -> volume AVRCP absolu (0..127). */
static uint8_t toAvrcpVolume(uint8_t volume50) {
  long mapped = map((long)volume50, VOLUME_MIN, VOLUME_MAX, 0L, 127L);
  if (mapped < 0)   mapped = 0;
  if (mapped > 127) mapped = 127;
  return (uint8_t)mapped;
}

/**
 * Sélection de l'enceinte lors du balayage Bluetooth Classic.
 * Appelée par ESP32-A2DP pour chaque périphérique compatible audio.
 * On n'accepte que les appareils dans le rayon de 20 m (RSSI >= -80 dBm).
 */
static bool onSpeakerDiscovered(const char *ssid, esp_bd_addr_t /*address*/, int rssi) {
  Serial.printf("[A2DP] Détecté : %s  RSSI=%d dBm\n", (ssid != nullptr) ? ssid : "(inconnu)", rssi);

  if (rssi < RSSI_THRESHOLD_DBm) {
    Serial.println("[A2DP] Hors rayon 20 m -> ignoré.");
    return false;
  }

  strncpy(speakerName, (ssid != nullptr) ? ssid : "", SPEAKER_NAME_MAX - 1);
  speakerName[SPEAKER_NAME_MAX - 1] = '\0';
  speakerRssi  = rssi;
  speakerFound = true;

  Serial.printf("[A2DP] Enceinte cible retenue : %s\n", speakerName);
  return true;   // -> ESP32-A2DP lance la connexion A2DP
}

/** Réapplication immédiate du volume calibré (anti-sabotage). */
static void enforceVolume() {
  if (!lockEnabled) return;
  if (!a2dpSource.is_connected()) return;
  a2dpSource.set_volume(toAvrcpVolume(calibratedVolume));
  Serial.printf("[A2DP] Volume réappliqué : %d/50\n", (int)calibratedVolume);
}

/** État de la liaison A2DP. */
static void onA2dpConnection(esp_a2d_connection_state_t state, void * /*obj*/) {
  if (state == ESP_A2D_CONNECTION_STATE_CONNECTED) {
    Serial.println("[A2DP] Enceinte connectée.");
    // Le volume calibré est poussé dès l'établissement de la liaison.
    a2dpSource.set_volume(toAvrcpVolume(calibratedVolume));
    notifyStatus(buildStatus());
  } else if (state == ESP_A2D_CONNECTION_STATE_DISCONNECTED) {
    Serial.println("[A2DP] Enceinte déconnectée.");
    speakerFound = false;
    notifyStatus(buildStatus());
  }
}

/**
 * Boutons physiques de l'enceinte (AVRCP passthrough).
 * Toute modification manuelle du volume déclenche une réapplication immédiate.
 */
static void onAvrcpPassthru(uint8_t key, bool released) {
  if (released) return;

  if (key == ESP_AVRC_PT_CMD_VOL_UP ||
      key == ESP_AVRC_PT_CMD_VOL_DOWN ||
      key == ESP_AVRC_PT_CMD_MUTE) {
    sabotageAttempts++;
    Serial.printf("[A2DP] Manipulation volume #%u détectée -> correction.\n", sabotageAttempts);
    enforceVolume();
  }
}

/**
 * Relance le balayage Bluetooth Classic de l'enceinte (utilisé par la
 * commande CMD_RESCAN_SPEAKER de l'application Android).
 */
static void rescanSpeaker() {
  Serial.println("[A2DP] Redémarrage du balayage (filtre RSSI 20 m).");
  speakerFound = false;
  a2dpSource.disconnect();
  a2dpSource.set_auto_reconnect(false);
  a2dpSource.start();
  a2dpSource.set_auto_reconnect(true, 5);
}

/** Relais d'alimentation (ALLUMER / ÉTEINDRE). */
static void setPower(bool on) {
  powerOn = on;
  digitalWrite(RELAY_PIN, on ? RELAY_ACTIVE_LEVEL
                             : (RELAY_ACTIVE_LEVEL == LOW ? HIGH : LOW));
  Serial.printf("[RELAIS] Alimentation enceinte : %s\n", on ? "ON" : "OFF");
}

// ===========================================================================
// 4. Statut et notifications BLE
// ===========================================================================

static String buildStatus() {
  String s = "AUTH:";
  s += authenticated ? "1" : "0";
  s += ";VOL:";
  s += String(calibratedVolume);
  s += ";LOCK:";
  s += lockEnabled ? "1" : "0";
  s += ";PWR:";
  s += powerOn ? "1" : "0";
  s += ";RSSI:";
  s += String(speakerRssi);
  s += ";SPK:";
  s += String(speakerName);
  return s;
}

static void notifyStatus(const String &text) {
  Serial.printf("[BLE] %s\n", text.c_str());
  if (pStatusChar != nullptr && deviceConnected) {
    pStatusChar->setValue(text.c_str());
    pStatusChar->notify();
  }
}

// ===========================================================================
// 5. Callbacks BLE (GATT)
// ===========================================================================

class GuardianServerCallbacks : public BLEServerCallbacks {
  void onConnect(BLEServer * /*server*/) override {
    deviceConnected = true;
    Serial.println("[BLE] Application Android connectée.");
    notifyStatus(buildStatus());
  }

  void onDisconnect(BLEServer * /*server*/) override {
    deviceConnected = false;
    authenticated   = false;
    Serial.println("[BLE] Application Android déconnectée.");
    // Rendre le boîtier de nouveau découvrable.
    BLEDevice::startAdvertising();
  }
};

class PinCallbacks : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic *characteristic) override {
    std::string raw = characteristic->getValue();
    String pin(raw.c_str());

    if (pin == PIN_CODE) {
      authenticated = true;
      Serial.println("[BLE] PIN correct -> administrateur authentifié.");
      notifyStatus("AUTH_OK");
    } else {
      authenticated = false;
      Serial.println("[BLE] PIN incorrect.");
      notifyStatus("AUTH_KO");
    }
  }
};

class CommandCallbacks : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic *characteristic) override {
    std::string raw = characteristic->getValue();
    if (raw.size() < 1) return;

    uint8_t cmd = (uint8_t)raw[0];
    uint8_t arg = (raw.size() > 1) ? (uint8_t)raw[1] : 0x00;

    // La simple lecture de l'état reste possible sans authentification.
    if (cmd == CMD_GET_STATUS) {
      notifyStatus(buildStatus());
      return;
    }

    // Toutes les autres commandes exigent le code PIN administrateur.
    if (!authenticated) {
      notifyStatus("AUTH_REQUIRED");
      return;
    }

    switch (cmd) {
      case CMD_SET_VOLUME:
        calibratedVolume = constrain(arg, VOLUME_MIN, VOLUME_MAX);
        Serial.printf("[BLE] Nouveau calibrage volume : %d/50\n", (int)calibratedVolume);
        enforceVolume();
        saveState();
        break;

      case CMD_SET_LOCK:
        lockEnabled = (arg != 0x00);
        Serial.printf("[BLE] Verrouillage anti-sabotage : %s\n", lockEnabled ? "ON" : "OFF");
        if (lockEnabled) enforceVolume();
        saveState();
        break;

      case CMD_SET_POWER:
        setPower(arg != 0x00);
        saveState();
        break;

      case CMD_RESCAN_SPEAKER:
        Serial.println("[BLE] Relance du balayage de l'enceinte (20 m).");
        rescanSpeaker();
        break;

      default:
        Serial.printf("[BLE] Commande inconnue : 0x%02X\n", cmd);
        notifyStatus("UNKNOWN_CMD");
        return;
    }

    notifyStatus(buildStatus());
  }
};

// ===========================================================================
// 6. Initialisation
// ===========================================================================

static void setupA2dp() {
  // BTDM : coexistence Bluetooth Classic (A2DP) + BLE sur le même ESP32.
  a2dpSource.set_default_bt_mode(ESP_BT_MODE_BTDM);
  a2dpSource.set_local_name(BLE_NAME);
  a2dpSource.set_ssp_enabled(true);               // appariement sécurisé (SSP)
  a2dpSource.set_auto_reconnect(true, 5);         // reconnexion automatique
  a2dpSource.set_data_callback_in_frames(provideSilence);
  a2dpSource.set_ssid_callback(onSpeakerDiscovered);
  a2dpSource.set_on_connection_state_changed(onA2dpConnection);
  a2dpSource.set_avrc_passthru_command_callback(onAvrcpPassthru);
  a2dpSource.set_volume(toAvrcpVolume(calibratedVolume));

  a2dpSource.start();   // balayage Bluetooth Classic (filtre RSSI 20 m)
  Serial.println("[A2DP] Démarrage : recherche d'enceinte dans un rayon de 20 m.");
}

static void setupBle() {
  BLEDevice::init(BLE_NAME);

  BLEServer *server = BLEDevice::createServer();
  server->setCallbacks(new GuardianServerCallbacks());

  BLEService *service = server->createService(SERVICE_UUID);

  pPinChar = service->createCharacteristic(
      PIN_CHAR_UUID, BLECharacteristic::PROPERTY_WRITE);
  pPinChar->setCallbacks(new PinCallbacks());

  pCmdChar = service->createCharacteristic(
      COMMAND_CHAR_UUID, BLECharacteristic::PROPERTY_WRITE);
  pCmdChar->setCallbacks(new CommandCallbacks());

  pStatusChar = service->createCharacteristic(
      STATUS_CHAR_UUID,
      BLECharacteristic::PROPERTY_READ | BLECharacteristic::PROPERTY_NOTIFY);
  pStatusChar->addDescriptor(new BLE2902());

  service->start();

  BLEAdvertising *advertising = BLEDevice::getAdvertising();
  advertising->addServiceUUID(SERVICE_UUID);
  advertising->setScanResponse(true);
  advertising->setMinPreferred(0x06);
  advertising->setMinPreferred(0x12);
  BLEDevice::startAdvertising();

  Serial.printf("[BLE] Serveur GATT démarré (nom : %s).\n", BLE_NAME);
}

void setup() {
  Serial.begin(115200);
  delay(200);

  pinMode(RELAY_PIN, OUTPUT);

  loadState();       // restaure le volume, le verrou et l'alimentation (NVS)
  setPower(powerOn);

  setupA2dp();       // initialise d'abord le BT en mode BTDM
  setupBle();        // puis le serveur GATT BLE

  Serial.println("BT-Guardian prêt.");
}

// ===========================================================================
// 7. Boucle principale
// ===========================================================================

void loop() {
  // Correction instantanée et périodique du volume (anti-sabotage).
  if (lockEnabled && (millis() - lastEnforceMs) >= ENFORCE_INTERVAL_MS) {
    lastEnforceMs = millis();
    enforceVolume();
  }

  delay(100);   // laisse le cœur Bluetooth respirer
}
