# Firmware ESP32 — BT-Guardian

Sketch Arduino du boîtier (`bt_guardian.ino`), à flasher sur un **ESP32-WROOM-32**.

## Matériel

| Élément | Broche / câblage |
| --- | --- |
| Relais 5V optocouplé (1 canal) | `IN` ← **GPIO 26** |
| Alimentation relais | `VCC` ← `5V / VIN`, `GND` ← `GND` |
| Enceinte | alimentation coupée par les bornes **COM** et **NO** du relais |

## Dépendances

- Cœur Arduino ESP32 (≥ 2.0.x, pour A2DP + BLE simultanés).
- Bibliothèque **ESP32-A2DP** de Phil Schatzmann (A2DP source + AVRCP).
  - Arduino IDE : *Croquis → Inclure une bibliothèque → Gérer les bibliothèques* → `ESP32-A2DP`.
  - PlatformIO : `lib_deps = https://github.com/pschatzmann/ESP32-A2DP.git#v1.8.12` (déjà dans `platformio.ini`; la bibliothèque n'est pas dans le registre PlatformIO).
  - Plateforme épinglée `espressif32@6.13.0` (cœur Arduino 2.0.17) : le cœur 3.x n'est pas compatible avec ce code.

## Configuration (en tête de `bt_guardian.ino`)

| Constante | Défaut | Rôle |
| --- | --- | --- |
| `PIN_CODE` | `"123456"` | Code PIN administrateur requis pour toute commande BLE |
| `RSSI_THRESHOLD_DBm` | `-80` | Seuil de détection (~20 m) |
| `VOLUME_DEFAULT` | `10` | Calibrage initial (10/50, soit 20 %) |
| `ENFORCE_INTERVAL_MS` | `2000` | Période de réapplication anti-sabotage |
| `RELAY_ACTIVE_LEVEL` | `LOW` | Logique du module relais |

## Flasher

1. Ouvrir `bt_guardian.ino` dans Arduino IDE.
2. Sélectionner la carte **ESP32 Dev Module** et le bon port série.
3. Téléverser.
4. Ouvrir le moniteur série (115200 bauds) pour suivre les journaux `[A2DP]` / `[BLE]`.

## Comportement

- Le boîtier recherche automatiquement une enceinte Bluetooth dans un rayon de 20 m
  (`ssid_callback` filtré sur RSSI ≥ -80 dBm) et établit une liaison A2DP/AVRCP exclusive.
- Un flux audio de silence est maintenu pour conserver la liaison (anti-détournement).
- Le volume calibré est poussé en AVRCP absolu (0–127) puis réappliqué toutes les 2 s
  et dès qu'une touche volume de l'enceinte est détectée (AVRCP passthrough).
- Le relais d'alimentation n'est commandé que après authentification par code PIN.

## Limites connues

- Le fabricant de l'enceinte doit accepter le profil A2DP sink / AVRCP target.
- Le seuil RSSI doit être resserré (`-82` à `-85 dBm`) en intérieur avec murs épais.
- Le flux de silence rend la liaison exclusive : aucun autre téléphone ne peut
  diffuser sur l'enceinte tant que le boîtier est connecté.
