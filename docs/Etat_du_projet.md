# État du projet BT-Guardian

Document de suivi : ce qui est fait, ce qui est bloqué, et les décisions attendues.
Le cahier des charges (`Cahier_des_Charges_Technique.md`) reste la référence technique d'origine.

## 1. Ce qui est fait (sur `main`)

| Élément | État | Vérification |
|---|---|---|
| Application Android (APK) : écran, PIN, volume, verrouillage, alimentation | Codée | Tests UI instrumentés (6) sur émulateur API 34 : **verts** |
| Logique de protocole BLE (trames, statut) | Codée | Tests unitaires JUnit : **verts** |
| Firmware ESP32 `bt_guardian.ino` (A2DP source, AVRCP, NVS, relais GPIO 26) | Codé | Compilation CI : **verte**. Pas testé sur matériel |
| Compilation automatique APK et firmware | En place | Workflows `build-apk.yml`, `build-firmware.yml`, `android-ui-tests.yml` |
| Licence Apache-2.0 | Ajoutée | — |

## 2. Ce qui n'est PAS vérifié

- **Aucun essai sur matériel réel** : ni ESP32, ni relais, ni enceinte.
- Appairage, volume AVRCP et coupure du relais : jamais testés en conditions réelles.
- Portée de 20 m et seuil RSSI `-80 dBm` : estimation du cahier des charges, non mesurée.
- Sécurité : le PIN par défaut `123456` est faible. Le chiffrement de la liaison BLE n'est pas vérifié.

## 3. Limites connues de la conception actuelle

1. **Les téléphones des enfants ne peuvent pas se connecter à l'enceinte** : le boîtier garde la liaison en exclusivité (point 4 du cahier des charges). C'est incompatible avec un usage familial normal.
2. **Le boîtier n'envoie que du silence** : il ne diffuse aucune musique. La source audio n'est pas définie dans le cahier des charges.
3. **Le relais coupe le courant**, ce qui a été refusé comme solution de contrôle du son.
4. **Un boîtier ne peut pas bloquer le toucher** des boutons de l'enceinte.

## 4. Plan de test

Le protocole de test de faisabilité (ESP32 récepteur + émetteur, plafond de volume) est décrit dans `plan_de_test_audio.md`. Il se fait avec un ESP32, un petit module audio et une enceinte quelconque, avant tout achat important.

## 5. Décisions attendues

Ces choix ne sont pas faits. Le projet ne peut pas avancer davantage sans eux.

- **D1 — Usage** : le boîtier sert-il (a) à un usage familial avec les téléphones des enfants, (b) à un contrôle centralisé d'une enceinte fixe, ou (c) le projet est-il mis en pause ?
- **D2 — Source audio** : la musique vient-elle du téléphone directement vers l'enceinte (pas de boîtier audio), ou doit-elle passer par le boîtier ?
- **D3 — Relais** : conservé (coupure du courant) ou retiré ?
- **D4 — Enceinte cible** : marque et modèle exacts, pour vérifier une éventuelle limite de volume dans son appli ou une entrée jack.

Tant que D1 et D2 ne sont pas tranchés, aucune modification du firmware audio n'est justifiée.
