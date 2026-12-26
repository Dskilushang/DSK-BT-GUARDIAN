# État du projet BT-Guardian

Document de suivi : ce qui est fait, ce qui n'est pas vérifié, et les décisions.
Le cahier des charges (`Cahier_des_Charges_Technique.md`) reste la référence technique ; ses décisions du 2026-12-26 y sont notées en tête de document.

## 1. Décisions

| # | Sujet | Décision |
|---|---|---|
| D1 | Usage | **Contrôle centralisé d'une enceinte fixe** par un seul administrateur. Les téléphones tiers ne se connectent pas. |
| D2 | Source audio | **Ouvert** : la musique vient-elle du téléphone directement, ou passe-t-elle par le boîtier ? |
| D3 | Relais | **Retiré** : le boîtier ne coupe plus le courant. |
| D4 | Enceinte cible | **Inconnue** pour l'instant : marque et modèle à préciser plus tard. |

## 2. Ce qui est fait (sur `main`)

| Élément | État | Vérification |
|---|---|---|
| Application Android (APK) : écran, PIN, volume, verrouillage | Codée | Tests UI instrumentés sur émulateur API 34 : verts (avant retrait du relais) |
| Logique de protocole BLE | Codée | Tests unitaires JUnit : verts (avant retrait du relais) |
| Firmware ESP32 `bt_guardian.ino` (A2DP source, AVRCP, NVS) | Codé | Compilation CI verte (avant retrait du relais) |
| Compilation automatique APK et firmware | En place | Workflows `build-apk.yml`, `build-firmware.yml`, `android-ui-tests.yml` |
| Licence Apache-2.0 | Ajoutée | — |

Le retrait du relais (D3) est fait dans le code et la documentation. Les vérifications automatiques sont relancées par la PR qui l'introduit.

## 3. Ce qui n'est PAS vérifié

- **Aucun essai sur matériel réel** : ni ESP32, ni enceinte.
- Appairage, volume AVRCP, réapplication du volume : jamais testés en conditions réelles.
- Portée de 20 m et seuil RSSI `-80 dBm` : estimation, non mesurée.
- Sécurité : le PIN par défaut `123456` est faible. Le chiffrement de la liaison BLE n'est pas vérifié.

## 4. Limites connues

1. **Les téléphones des enfants ne peuvent pas se connecter** : le boîtier garde la liaison en exclusivité. C'est cohérent avec D1 (usage centralisé), mais pas avec un usage familial.
2. **Le boîtier n'envoie que du silence** : il ne diffuse aucune musique. La source audio reste à définir (D2).
3. **Un boîtier ne peut pas empêcher le toucher** des boutons de l'enceinte. La protection physique (emplacement, fixation, enceinte à application) reste à traiter hors électronique.

## 5. Plan de test

Le protocole de faisabilité (recevoir et émettre en même temps, plafonner le volume) est dans `plan_de_test_audio.md`. Il ne dépend pas de la marque de l'enceinte, mais D2 doit être tranché avant de le lancer.

## 6. Documents à ne pas utiliser

- `schema_cablage.svg` : **obsolète** (il représente le relais retiré par D3).
