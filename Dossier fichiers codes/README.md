# BT-Guardian : Contrôleur et Protection d'Enceinte Bluetooth (20m)

Ce dépôt contient l'ensemble du projet **BT-Guardian** :
1. `docs/Cahier_des_Charges_Technique.md` : Spécifications complètes, schéma de câblage et sécurité.
2. `esp32_firmware/bt_guardian.ino` : Code Arduino/ESP32 (scan 20m, anti-sabotage volume, relais alimentation, PIN BLE).
3. `android_app/` : Code source complet de l'application mobile Android (Kotlin).
4. `.github/workflows/build-apk.yml` : Pipeline GitHub Actions pour générer l'APK automatiquement.

## Comment obtenir votre fichier `.apk` sur GitHub en 3 étapes :
1. Créez un nouveau dépôt sur votre compte **GitHub** et importez tous les fichiers de ce dossier ZIP.
2. Allez dans l'onglet **Actions** de votre dépôt GitHub : la compilation démarre automatiquement.
3. Une fois la coche verte affichée (~2 minutes), cliquez sur le workflow terminé et téléchargez **`BT-Guardian-APK`** dans la section **Artifacts**.
