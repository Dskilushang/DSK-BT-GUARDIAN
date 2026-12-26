# BT-Guardian

**Contrôleur et protection d'enceinte Bluetooth anti-sabotage (rayon 20 m).**

Le projet associe un boîtier autonome **ESP32** et une application **Android** (Kotlin)
compilable automatiquement en APK via GitHub Actions.

- **Détection** automatique des enceintes dans un rayon d'environ 20 m (`RSSI >= -80 dBm`).
- **Verrouillage du volume** calibré par l'administrateur (défaut `10/50`, soit 20 %)
  avec correction instantanée en cas de manipulation des boutons physiques.
- **Protection de l'alimentation** par relais piloté uniquement après authentification
  au moyen d'un **code PIN à 6 chiffres**.
- **Anti-détournement** : liaison Bluetooth A2DP/AVRCP exclusive maintenue avec l'enceinte.

> Spécifications complètes : [`docs/Cahier_des_Charges_Technique.md`](docs/Cahier_des_Charges_Technique.md)
> · Analyse et protocole : [`docs/Architecture.md`](docs/Architecture.md)

---

## Arborescence du projet

```
DSK-BT-GUARDIAN/
├── README.md
├── LICENSE                              # Apache-2.0
├── .gitignore
├── .github/workflows/
│   ├── build-apk.yml                    # tests unitaires + APK Android
│   └── build-firmware.yml               # compilation du firmware (PlatformIO)
├── docs/
│   ├── Cahier_des_Charges_Technique.md  # cahier des charges technique
│   ├── Architecture.md                  # architecture, protocole BLE, sécurité
│   └── schema_cablage.svg               # schéma de câblage (relais / GPIO 26)
├── esp32_firmware/
│   ├── bt_guardian.ino                  # firmware Arduino du boîtier ESP32
│   ├── platformio.ini                   # build PlatformIO (alternative)
│   └── README.md                        # câblage, dépendances, flashing
└── android_app/
    ├── settings.gradle.kts
    ├── build.gradle.kts
    ├── gradle.properties
    ├── gradlew · gradlew.bat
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

---

## 1. Firmware ESP32

Carte **ESP32-WROOM-32**, relais 5 V optocouplé sur **GPIO 26** (contact NO).

- Dépendance : bibliothèque **ESP32-A2DP** (Phil Schatzmann) + cœur Arduino ESP32 ≥ 2.0.
- Configuration en tête de `esp32_firmware/bt_guardian.ino` :
  `PIN_CODE` (défaut `123456`), `RSSI_THRESHOLD_DBm` (défaut `-80`), `VOLUME_DEFAULT`
  (défaut `10`), `RELAY_ACTIVE_LEVEL`.
- **Persistance NVS** : le volume calibré, l'état du verrouillage et l'alimentation de
  l'enceinte sont sauvegardés et restaurés automatiquement au redémarrage.
- **CI firmware** : le workflow *Build Firmware* (PlatformIO) compile le `.ino` à chaque
  push sur `main` et publie le binaire `BT-Guardian-Firmware`.

Schéma de câblage : [`docs/schema_cablage.svg`](docs/schema_cablage.svg).
Voir [`esp32_firmware/README.md`](esp32_firmware/README.md) pour le câblage détaillé,
les dépendances et la procédure de flash (Arduino IDE ou PlatformIO).

## 2. Application Android

Kotlin · `compileSdk 34` · `minSdk 26` · JDK 17.

```bash
cd android_app
./gradlew :app:testDebugUnitTest   # tests du protocole BLE
./gradlew :app:assembleDebug       # APK
# APK : android_app/app/build/outputs/apk/debug/app-debug.apk
```

Ouverture dans Android Studio : dossier `android_app/`.

## 3. Obtenir l'APK via GitHub Actions (3 étapes)

1. Créez un dépôt sur votre compte **GitHub** et poussez ces fichiers.
2. Allez dans l'onglet **Actions** : le workflow *Build APK* démarre automatiquement.
3. Après la coche verte (~2 min), ouvrez le workflow puis téléchargez l'artefact
   **`BT-Guardian-APK`** (section *Artifacts*).

Le workflow se déclenche à chaque `push` sur `main` et manuellement
(`workflow_dispatch`). Voir [`.github/workflows/build-apk.yml`](.github/workflows/build-apk.yml).
Le firmware est compilé par [`.github/workflows/build-firmware.yml`](.github/workflows/build-firmware.yml).

---

## Protocole BLE (résumé)

| Élément | UUID |
| --- | --- |
| Service | `6E400001-B5A3-F393-E0A9-E50E24DCCA9E` |
| PIN (write) | `6E400002-B5A3-F393-E0A9-E50E24DCCA9E` |
| Commande (write) | `6E400003-B5A3-F393-E0A9-E50E24DCCA9E` |
| Statut (read/notify) | `6E400004-B5A3-F393-E0A9-E50E24DCCA9E` |

Statut notifié par le boîtier :
`AUTH:1;VOL:10;LOCK:1;PWR:0;RSSI:-75;SPK:NomEnceinte`.

Détail des opcodes et de la sécurité : [`docs/Architecture.md`](docs/Architecture.md#4-protocole-ble).

---

## Sécurité et limites

- Code PIN administrateur requis pour le volume, le verrouillage et le relais.
- Seuil RSSI indicatif : ajuster entre `-82` et `-85 dBm` en intérieur (murs épais).
- L'enceinte doit supporter A2DP sink / AVRCP target.
- Le maintien de la liaison par flux de silence rend la connexion exclusive : aucun
  autre téléphone ne peut diffuser sur l'enceinte tant que le boîtier est connecté.

---

## Licence

Projet sous licence **Apache-2.0** — voir [`LICENSE`](LICENSE).
La bibliothèque ESP32-A2DP utilisée par le firmware est également sous Apache-2.0.
