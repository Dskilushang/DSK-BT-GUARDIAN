# Architecture BT-Guardian — analyse et implémentation

Ce document analyse le [cahier des charges technique](Cahier_des_Charges_Technique.md)
et décrit la façon dont le dépôt l'implémente.

## 1. Rappel des exigences du CCT

| # | Exigence | Implémentation |
| --- | --- | --- |
| 1 | Détecter les enceintes Bluetooth dans un rayon d'environ 20 m | Scan Bluetooth Classic filtré `RSSI >= -80 dBm` (`ssid_callback` de ESP32-A2DP) |
| 2 | Verrouiller le volume à un niveau calibré (défaut `10/50`) | Volume AVRCP absolu 0–127 + réapplication toutes les 2 s et sur manipulation |
| 3 | Protéger l'alimentation via relais piloté après authentification PIN | `GPIO 26` + commande BLE `CMD_SET_POWER` soumise au PIN |
| 4 | Empêcher le détournement Bluetooth | Liaison A2DP/AVRCP exclusive maintenue par un flux de silence |
| 5 | Application Android Kotlin compilable en APK via GitHub Actions | `android_app/` (Kotlin, SDK 34 / minSdk 26) + `.github/workflows/build-apk.yml` |
| 6 | Aucune commande BLE sans PIN administrateur | `PIN_CODE` vérifié côté firmware avant tout opcode de commande |

## 2. Architecture matérielle

Schéma de câblage vectoriel : [`schema_cablage.svg`](schema_cablage.svg).

```
                 +-----------------------+        Bluetooth Classic
   Enceinte ------+ COM / NO (relais)     |        (A2DP + AVRCP)
   (alimentation) +----------+------------+
                             |
   5V/2A ou LiPo --+--> VCC  |  ESP32-WROOM-32
   GND -----------+--> GND  |
   GPIO 26 -------+--> IN   |
```

- **Relais** : 5 V optocouplé, 1 canal, contact **NO** (Normalement Ouvert) → l'enceinte
  est alimentée uniquement lorsque le relais est activé.
- **Microcontrôleur** : ESP32-WROOM-32 (double cœur, BT Classic + BLE 4.2).

## 3. Architecture logicielle

### 3.1 Firmware ESP32 (`esp32_firmware/bt_guardian.ino`)

Deux piles Bluetooth fonctionnant simultanément (`ESP_BT_MODE_BTDM`) :

1. **Bluetooth Classic (A2DP source + AVRCP controller)**
   - `BluetoothA2DPSource` (bibliothèque ESP32-A2DP).
   - `set_ssid_callback()` : filtre les périphériques audio par `RSSI >= -80 dBm`.
   - `provideSilence()` : maintient le transport A2DP (liaison exclusive).
   - `set_volume()` : pousse le volume en AVRCP absolu (0–127).
   - `set_avrc_passthru_command_callback()` : détecte les boutons physiques volume de
     l'enceinte et déclenche une correction immédiate.

2. **BLE GATT Server**
   - Service `6E400001-…` avec 3 caractéristiques :
     - `PIN` (write) : authentification ;
     - `COMMAND` (write) : volume / verrou / relais / statut / rescan ;
     - `STATUS` (read + notify) : relevé d'état.

3. **Persistance NVS** (`Preferences`)
   - Le volume calibré, l'état du verrouillage et l'alimentation sont écrits en NVS à
     chaque commande puis relus au démarrage (`loadState()` / `saveState()`).

### 3.2 Application Android (`android_app/`)

```
MainActivity ── utilise ──> GuardianBleManager ──> BluetoothGatt
     │                             │
     └─ UI (XML)                   └─ GuardianProtocol (UUIDs, trames, parsing)
```

- `MainActivity` : interface, permissions runtime, liaison des commandes à l'UI.
- `GuardianBleManager` : scan BLE, connexion GATT, notifications, envoi des trames.
- `GuardianProtocol` : référentiel unique des UUIDs, opcodes et du format de statut.

## 4. Protocole BLE

### 4.1 UUID

| Élément | UUID |
| --- | --- |
| Service | `6E400001-B5A3-F393-E0A9-E50E24DCCA9E` |
| Caractéristique PIN (write) | `6E400002-B5A3-F393-E0A9-E50E24DCCA9E` |
| Caractéristique Commande (write) | `6E400003-B5A3-F393-E0A9-E50E24DCCA9E` |
| Caractéristique Statut (read/notify) | `6E400004-B5A3-F393-E0A9-E50E24DCCA9E` |

### 4.2 Trames de commande (caractéristique Commande)

| Opcode | Nom | Charge utile | Effet |
| --- | --- | --- | --- |
| `0x01` | `CMD_SET_VOLUME` | 1 octet (0–50) | Modifie le calibrage et réapplique le volume |
| `0x02` | `CMD_SET_LOCK` | `0x00` / `0x01` | Active / désactive le verrouillage anti-sabotage |
| `0x03` | `CMD_SET_POWER` | `0x00` / `0x01` | Commande le relais d'alimentation |
| `0x04` | `CMD_GET_STATUS` | — | Relevé d'état (possible sans PIN) |
| `0x05` | `CMD_RESCAN_SPEAKER` | — | Relance le balayage de l'enceinte (20 m) |

Les opcodes `0x01`, `0x02`, `0x03` et `0x05` sont refusés (`AUTH_REQUIRED`) si le PIN
n'a pas été validé.

### 4.3 Format du statut (notification)

```
AUTH:1;VOL:10;LOCK:1;PWR:0;RSSI:-75;SPK:NomEnceinte
```

| Champ | Signification |
| --- | --- |
| `AUTH` | `1` si l'administrateur est authentifié |
| `VOL` | Calibrage courant (0–50) |
| `LOCK` | Verrouillage anti-sabotage (`1`/`0`) |
| `PWR` | Relais d'alimentation (`1` = enceinte allumée) |
| `RSSI` | Dernier niveau de signal de l'enceinte (dBm) |
| `SPK` | Nom Bluetooth de l'enceinte |

Notifications spéciales : `AUTH_OK`, `AUTH_KO`, `AUTH_REQUIRED`, `UNKNOWN_CMD`.

## 5. Sécurité

- **PIN administrateur** : 6 chiffres, défaut `123456`, modifiable via `PIN_CODE` dans
  le firmware. Il est demandé à chaque connexion ; toute commande sensible est refusée
  sans authentification.
- **Liaison exclusive** : le flux de silence A2DP empêche un autre téléphone de
  s'associer à l'enceinte tant que le boîtier est actif.
- **Appariement SSP** : `set_ssp_enabled(true)` sur la source A2DP.

## 6. Limites techniques

- La portée de 20 m est une estimation en champ libre ; en intérieur, resserrer le
  seuil entre `-82` et `-85 dBm`.
- L'enceinte doit implémenter A2DP sink et AVRCP target.
- La réapplication du volume repose sur l'AVRCP absolu ; certaines enceintes qui
  n'acceptent pas cette commande nécessiteront un réglage de `RELAY_ACTIVE_LEVEL`
  ou une adaptation firmware.
- Les permissions Android évoluent : `BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT` (API 31+)
  ou `ACCESS_FINE_LOCATION` (API 26–30).

## 7. Arborescence du dépôt

```
DSK-BT-GUARDIAN/
├── README.md
├── LICENSE                              # Apache-2.0
├── .gitignore
├── .github/workflows/
│   ├── build-apk.yml                    # tests unitaires + APK Android
│   └── build-firmware.yml               # compilation du firmware (PlatformIO)
├── docs/
│   ├── Cahier_des_Charges_Technique.md  # spécifications d'origine
│   ├── Architecture.md                  # ce document
│   └── schema_cablage.svg               # schéma de câblage
├── esp32_firmware/
│   ├── bt_guardian.ino                  # firmware ESP32
│   ├── platformio.ini                   # build PlatformIO
│   └── README.md                        # flashing / configuration
└── android_app/
    ├── settings.gradle.kts
    ├── build.gradle.kts
    ├── gradle.properties
    ├── gradlew / gradlew.bat
    ├── gradle/wrapper/{gradle-wrapper.jar,gradle-wrapper.properties}
    └── app/
        ├── build.gradle.kts
        ├── proguard-rules.pro
        └── src/
            ├── main/
            │   ├── AndroidManifest.xml
            │   ├── java/com/diy/btguardian/
            │   │   ├── MainActivity.kt
            │   │   └── ble/{GuardianBleManager.kt,GuardianProtocol.kt}
            │   └── res/
            │       ├── layout/activity_main.xml
            │       ├── values/{strings.xml,colors.xml,themes.xml}
            │       └── mipmap-*/{ic_launcher.png,ic_launcher_round.png}
            └── test/java/com/diy/btguardian/ble/GuardianProtocolTest.kt
```
