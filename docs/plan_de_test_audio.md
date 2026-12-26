# Plan de test — faisabilité du plafond de volume (sans modèle d'enceinte précis)

Objectif : répondre à une seule question avant tout achat en quantité :

> Un ESP32 peut-il **recevoir** la musique d'un téléphone **et** la **renvoyer** à une enceinte quelconque, tout en **limitant le volume maximum** ?

Ce test ne dépend d'aucune marque. On utilise une enceinte Bluetooth **quelconque** (la moins chère disponible), un téléphone, et l'ESP32.

## 1. Matériel minimum

| Élément | Rôle | Remarque |
|---|---|---|
| 1 carte ESP32 (DevKit) | Le « boîtier » | Déjà prévu par le projet |
| 1 module DAC/amplificateur I2S (ex. PCM5102 ou MAX98357A) | Sortie audio propre | Ou la sortie DAC interne de l'ESP32 (moins bonne qualité) |
| 1 enceinte Bluetooth quelconque | Cible de test | Pas besoin qu'elle soit bonne |
| 1 téléphone Android | Source de la musique des enfants | |
| 1 appli « sonomètre » sur téléphone | Mesure approximative du niveau | Indicatif seulement, pas un appareil étalonné |
| Câbles dupont, alimentation USB | Montage | |

Pas de relais, pas de 230 V pour ce test.

## 2. Les 4 étapes, dans l'ordre

Chaque étape doit **réussir** avant de passer à la suivante.

### Étape 1 — Le boîtier reçoit la musique d'un téléphone
- Programme de test : ESP32 en **récepteur A2DP** (exemple de la bibliothèque ESP32-A2DP).
- Connecter le téléphone au boîtier, lancer une musique.
- **Réussi si** : le son sort du DAC/haut-parleur, sans coupure pendant 5 minutes.

### Étape 2 — Le boîtier envoie la musique à une enceinte
- Programme de test : ESP32 en **émetteur A2DP** (le firmware actuel du projet, qui envoie du silence, doit être adapté pour envoyer un vrai flux).
- Connecter l'enceinte quelconque au boîtier, envoyer une musique de test.
- **Réussi si** : l'enceinte joue le son sans coupure pendant 5 minutes.

### Étape 3 — Les deux en même temps (point critique)
- Programme de test : réception depuis le téléphone **et** émission vers l'enceinte, simultanément.
- **Réussi si** : les deux liaisons restent actives pendant **30 minutes**, sans coupure ni grésillement notable.
- **Échec probable** : la bibliothèque sait faire l'un ou l'autre de façon fiable, mais pas forcément les deux. Si c'est le cas, passer directement à la variante de la section 4.

### Étape 4 — Plafond de volume
- Dans le programme de l'étape 3, multiplier chaque échantillon audio par un **facteur de limitation** (ex. 0,5 pour un plafond à 50 % du niveau du téléphone).
- Régler le téléphone au **maximum**, mesurer le niveau à 1 m avec l'appli sonomètre, comparer avec et sans plafond.
- **Réussi si** : le niveau mesuré avec plafond est nettement plus bas (≈ 5 dB de moins par diviseur 2 en amplitude, à vérifier à l'oreille et au sonomètre) et le son reste propre (pas de distorsion).

## 3. Ce qu'on enregistre

Pour chaque étape : date, version de la bibliothèque, réussite ou échec, durée de test, et une phrase d'observation. Un tableau suffit.

## 4. Si l'étape 3 échoue : variante sans double liaison

- Un **récepteur Bluetooth audio** (module qui reçoit la musique et sort un signal analogique) remplace la partie « réception » de l'ESP32.
- Le signal passe ensuite dans un **petit amplificateur à gain limité** avant l'entrée jack de l'enceinte.
- À tester de la même façon : niveau maximum mesuré, qualité sonore, stabilité.

## 5. Limites de ce test

- Le sonomètre sur téléphone n'est **pas un appareil étalonné** : il donne une tendance, pas une mesure officielle.
- Les résultats dépendent de la qualité du DAC et de l'enceinte test. Un bon résultat ne garantit pas le même comportement avec une autre enceinte.
- La qualité audio avec deux liaisons Bluetooth peut être dégradée. Ce point doit être écouté, pas seulement mesuré.

## 6. Décision après le test

| Résultat | Suite |
|---|---|
| Étapes 1 à 4 réussies | Passer à la version « boîtier sur le chemin du son » |
| Étape 3 échoue, variante section 4 réussie | Passer à la variante récepteur + amplificateur |
| Les deux échouent | Abandonner le plafond automatique, revenir à un réglage manuel ou à un accord familial |
