# Protocole Bluetooth de l'Anker Roav Bolt (R5360)

[English](ROAV-BOLT-PROTOCOL.md)

30 décembre 2026. Firmware étudié : 0.5.34.

Ce document décrit comment un téléphone dialogue avec le Roav Bolt : connexion, voix, bouton, voyants, sons. Il vient de l'observation des échanges Bluetooth, d'essais sur un seul Bolt et de la lecture d'une sauvegarde de son firmware. Projet personnel, sans lien avec Anker ni Google.

**Niveau de preuve**, indiqué pour chaque point :

| Marque | Sens |
|---|---|
| ✅ | Vu sur un vrai Bolt |
| 📖 | Lu dans le firmware, pas essayé |
| ❓ | Supposé ou inconnu |

## 1. À ne jamais envoyer

Certains messages modifient l'appareil ou peuvent le rendre inutilisable.

| Message | Risque |
|---|---|
| **Groupe 2, en entier** | Mise à jour du firmware |
| (5,6) et (5,7) | 📖 Utilisent une zone mémoire jamais initialisée : écriture possible n'importe où en mémoire vive |
| (11,2) | 📖 Déclenche un événement interne choisi par son numéro, donc potentiellement n'importe quoi |
| (8,1) | 📖 Change le nom Bluetooth |
| (8,5) | 📖 Passe en mode appairage |
| (1,7) | 📖 Change les réglages du son et coupe l'écoute en cours |
| (9,4) | ✅ **Écriture permanente**, puis redémarrage. Utile une seule fois, voir partie 8 |

Deux autres précautions :

- **Ne pas maintenir le bouton 12 s.** Cela réinitialise le Bolt : appairages et activation du son sont effacés.
- **N'envoyer que des messages complets.** Les octets manquants seraient pris dans le message suivant, ce qui peut former une commande non voulue.

## 2. Connexion

Bluetooth classique, deux canaux RFCOMM ✅ :

| Canal | UUID du service | Numéro | Rôle |
|---|---|---:|---|
| Contrôle, « AudioWear » | `f8d1fbe4-7966-4334-8024-ff96c9330e15` | 20 | Commandes, bouton, état |
| Voix, « AudioWear Voice » | `81c2e72a-0591-443e-a1ff-05f988593351` | 21 | Son du micro, du Bolt vers le téléphone |

**Ordre à respecter :**

1. Appairer le Bolt avec le téléphone.
2. Ouvrir le canal contrôle, puis le canal voix.
3. **Quand les deux sont ouverts**, envoyer la poignée de main (partie 4) sur le canal contrôle.
4. Attendre (3,2) et (9,2). Sans réponse au bout de 3 s, tout fermer et recommencer.

Si un seul canal est ouvert, le Bolt jette ses réponses sans rien signaler.

À savoir aussi :

- **Une seule appli à la fois** peut tenir ces canaux ✅. Sur Android, l'appli Google les prend si elle a l'autorisation « Appareils à proximité ». Il faut la lui retirer.
- **Lire le canal voix sans pause.** Android gère seul le contrôle de flux tant que l'appli lit.
- **Attendre 1 à 2 s** entre une fermeture et une réouverture, le temps que le Bolt libère les canaux.
- **Au repos, un message peut arriver avec 0,5 s de retard** : la liaison passe en économie d'énergie ✅.

## 3. Forme des messages

La même dans les deux sens et sur les deux canaux ✅ :

```
octet 0      groupe
octet 1      commande
octets 2-3   longueur du contenu, 16 bits, octet de poids fort en premier
octets 4...  contenu, au format Protocol Buffers (vide si longueur = 0)
```

Dans ce document, `(8,6)` veut dire groupe 8, commande 6, en décimal. Les octets sont en hexadécimal : (1,10) s'écrit donc `01 0a`.

Exemple, ouvrir le micro :

```
08 06 00 02 08 01
│  │  │     └──── contenu : champ 1 = 1
│  │  └────────── longueur : 2
│  └───────────── commande 6
└──────────────── groupe 8
```

- Les messages se suivent sans séparateur. Une lecture Bluetooth peut en contenir plusieurs, ou seulement un morceau : il faut les recoller.
- Il n'y a ni somme de contrôle ni accusé de réception. Une seule erreur de longueur décale toute la suite.
- Une commande inconnue est ignorée sans réponse 📖.
- Les commandes sont à envoyer sur le canal contrôle. Ce qui est écrit sur le canal voix est ignoré 📖.

## 4. Poignée de main

Envoyée par le téléphone dès que les deux canaux sont ouverts ✅ :

```
05 0c 00 00                                premier envoi, seul
```

puis, environ 30 ms après, en un seul bloc :

```
04 02 00 00                                demande d'état
04 04 00 00   04 11 00 00   04 13 00 00    ignorés par ce firmware
04 15 00 00   0e 04 00 00                  ignorés par ce firmware
03 01 00 17 08 a2 03 10 80 c8 af a0 0b     informations du téléphone
      1a 0c 45 75 72 6f 70 65 2f 50 61 72 69 73
09 03 00 00                                demande de capacités
```

C'est la copie de ce qu'envoyait le téléphone d'origine. Le firmware n'a pas de traitement pour (5,12), (4,4), (4,17), (4,19), (4,21) et (14,4) 📖. Ils sont sans doute superflus, mais aucune version raccourcie n'a été essayée.

Contenu de (3,1) :

| Champ | Valeur | Sens |
|---|---|---|
| 1 | 418 | ❓ Constant dans les captures |
| 2 | Entier | Heure Unix en millisecondes, 32 bits de poids faible ✅ |
| 3 | `Europe/Paris` | Fuseau horaire. Absent des champs lus par ce firmware 📖 |

**Réponses du Bolt**, en 30 à 90 ms ✅ :

- **(3,2)** : informations de l'appareil. Utile : champ 4 = version du firmware, champ 9 = version détaillée. **Champ 5 = numéro de série et champ 8 = adresse Bluetooth : ne pas les écrire dans un journal partagé.**
- **(9,2)** : `09 02 00 02 08 00`.
- **(4,3)** : `04 03 00 04 10 05 18 64`, état de l'alimentation. Champ 3 = 100, sans doute un pourcentage ❓. Il manque parfois : ne pas l'exiger.

## 5. Voix

### Ouvrir et fermer le micro

| Octets | Effet |
|---|---|
| `08 06 00 02 08 01` | Ouvre le micro ✅ |
| `08 06 00 02 08 00` | Ferme le micro ✅ |

- Le Bolt n'arrête jamais de lui-même : un flux de plus de 9 minutes a été observé. C'est au téléphone de fermer.
- Il refuse d'ouvrir le micro pendant un appel, ou si l'un des deux canaux est fermé 📖.
- Après une fermeture, attendre (1,3) avant de rouvrir : une ouverture envoyée trop tôt est perdue 📖.

### « OK Google »

Le Bolt reconnaît lui-même le mot-clé. Il envoie (1,10) sur le canal contrôle et ouvre le micro tout seul ✅ :

```
01 0a 00 06 08 ac f4 06 10 01
```

| Champ | Sens |
|---|---|
| 1 | Temps depuis le démarrage du Bolt, en ms (ici 113 196) ✅ |
| 2 | Toujours 1 dans les relevés |

Le flux commence alors par du son **antérieur** à la détection : 1200 ms au plus 📖, 1,19 et 1,26 s mesurées ✅. Pour n'envoyer que la question à un assistant, retirer les 1200 premières millisecondes. Ne rien retirer quand c'est le téléphone qui a ouvert le micro.

L'assistant du téléphone peut aussi entendre « OK Google » et répondre en même temps ✅.

### Déroulement sur le canal voix

**(1,2), début** ✅

```
01 02 00 15 08 01 10 02 18 00 20 80 7d 28 08 30 10 38 18 40 00 48 00 50 00
```

| Champ | Valeur vue | Sens |
|---|---:|---|
| 1 | 0, 1, 2 | Numéro du flux, remis à zéro au démarrage (code et relevés concordent) |
| 4 | 16000 | Fréquence d'échantillonnage, en Hz |
| 5 | 8 | Sous-bandes SBC |
| 6 | 16 | Blocs SBC |
| 7 | 24 | Bitpool SBC |
| 10 | 0 ou 1 | 1 = ouvert par « OK Google », 0 = ouvert par le téléphone |
| 2, 3, 8, 9 | 2, 0, 0, 0 | ❓ |

**(1,4), son** ✅ : `01 04 00 36 0a 34`, puis 52 octets de son. Un message toutes les 8 ms, soit 125 par seconde.

**(1,3), fin** ✅ : `01 03 00 02 08 01`. Champ 1 = 1 ou 2, sens inconnu ❓. Prévoir une fin de secours si plus rien n'arrive pendant 700 ms.

### Décoder le son

Chaque bloc de 52 octets est une trame **SBC mono, 16 kHz, 8 sous-bandes, 16 blocs, bitpool 24, allocation loudness, sans son en-tête**. Il donne 128 échantillons.

Pour un décodeur SBC ordinaire, remettre 4 octets devant :

```
9c 31 18 <crc> <52 octets>
```

`crc` est le CRC-8 du format SBC (polynôme `1d`, valeur de départ `0f`), calculé sur `31 18` suivi des 4 premiers octets de la trame.

Le Bolt a deux micros mais n'envoie qu'une piste. Le son est propre mais faible : crête à -14 dBFS dans une capture faite en intérieur.

## 6. Bouton

Chaque geste arrive en (1,9) sur le canal contrôle. Le champ 1 est une liste d'octets ✅ :

| Geste | Message complet | Quand |
|---|---|---|
| Appui | `01 09 00 04 0a 02 01 02` | Tout de suite, avant tout autre geste |
| Appui court | `01 09 00 09 0a 07 06 07 08 0b 17 19 1c` | Environ 0,5 s après l'appui, une fois le double appui écarté |
| Double appui | `01 09 00 04 0a 02 1d 1e` | Environ 0,3 s après le second appui |
| Appui maintenu | `01 09 00 05 0a 03 18 19 1b` | Dès 0,5 s, sans attendre le relâchement |

- **Le bouton n'ouvre pas le micro.** Le téléphone doit envoyer (8,6).
- Le relâchement d'un appui maintenu n'est pas signalé 📖 : pas de mode « parler tant qu'on appuie ».
- Un double appui produit donc trois messages : appui, appui, double appui.
- **Pendant un appel**, le Bolt répond, refuse et raccroche lui-même, sans prévenir l'appli. Seul le double appui est encore transmis 📖 : l'ignorer à ce moment-là.
- Les nombres de la liste sont des numéros d'actions internes. Comparer la liste entière suffit.

## 7. Sons et voyants

Rien de permanent dans cette partie.

### Sons enregistrés dans le Bolt

| Octets | Effet |
|---|---|
| `08 0d 00 02 08 01` | Son de début d'écoute ✅ |
| `08 0d 00 02 08 02` | Son de fin d'écoute ✅ |

### Voyants, couleur prédéfinie

```
08 0c 00 07 08 02 12 03 <action> <animation> <couleur>
```

| Action | Effet 📖 |
|---:|---|
| 0 | Affiche |
| 1 | Modifie l'affichage en cours |
| 2 | Relance l'animation. S'envoie seule |
| 3 | ❓ |
| 4, 5, 6 | Afficher, éteindre, jouer une fois, sur une seconde couche |
| 7 | Éteint. S'envoie seule |
| 8 | Joue une fois |

| Animation 📖 | | Couleur 📖 | |
|---:|---|---:|---|
| 1 | Fixe | 0 | Blanc `ffffff` |
| 2 | Fondu | 1 | Blanc moyen `646464` |
| 3 | Clignotement | 2 | Bleu `1566f3` |
| 4 | Double impulsion | 3 | Orange `ff7c04` |
| 5 | Rotation | 4 | Orange tamisé `9b4b02` |
| 6 | Respiration tournante | 5 | Blanc très faible `202020` |
| 7 | « Connecté » | 6 | Vert `00ff00` |

Les couleurs à partir de 7 sortent de la table : ne pas les envoyer. Même prudence pour les animations absentes de ce tableau.

Exemples :

| Octets | Effet prévu |
|---|---|
| `08 0c 00 07 08 02 12 03 00 04 00` | Double impulsion blanche |
| `08 0c 00 07 08 02 12 03 00 05 01` | Blanc moyen qui tourne |
| `08 0c 00 07 08 02 12 03 00 01 04` | Orange tamisé fixe, vu sur l'appareil ✅ |
| `08 0c 00 05 08 02 12 01 07` | Éteindre |

Les animations 2 et 4 s'arrêtent d'elles-mêmes : l'appli du projet les relance toutes les 1,4 à 2 s. Le rendu exact des autres exemples reste à noter.

### Voyants, couleurs libres 📖

Une couleur par LED, 4 LED. Jamais essayé, et l'ordre physique des LED est inconnu :

```
08 0c 00 13 08 02 12 0f <action> <animation> ff <4 × rouge vert bleu>
```

## 8. Musique et appels par la prise jack

Le protocole ne contient **aucun message pour envoyer du son au Bolt**. Le son passe par les profils Bluetooth habituels, musique (A2DP) et mains-libres (HFP). Sur le Bolt étudié, ils étaient désactivés d'origine.

| Octets | Effet |
|---|---|
| `09 05 00 00` | Lire l'état, sans risque ✅ |
| `09 04 00 04 08 01 10 01` | **Écriture permanente** : active les deux, puis le Bolt redémarre ✅ |
| `09 04 00 04 08 00 10 00` | **Écriture permanente** : désactive les deux, puis redémarrage 📖 |

La réponse à la lecture a la même forme : `09 04 00 04 08 01 10 01`, champ 1 = musique, champ 2 = mains-libres. Un champ absent vaut 0.

Ne pas renvoyer (9,4) à chaque connexion : une fois suffit, tant que le Bolt n'est pas réinitialisé. Il faut parfois oublier puis réappairer le Bolt pour que le téléphone voie les nouveaux profils ❓.

## 9. Redémarrages et pannes

**Redémarrage volontaire 📖.** Si le Bolt voit l'appli seule ou le mains-libres seul, sans événement pendant 40 s, il oublie cet état. Après 40 s de plus au repos, il redémarre. Quand il voit les deux, cette minuterie ne tourne pas. Un redémarrage observé en essai tombe au bon moment pour ce mécanisme, sans que ce soit prouvé.

**Repérer un redémarrage ✅.** Deux messages donnent le temps écoulé depuis le démarrage : (1,10), champ 1, et (5,4). Si ce temps repart en arrière, le Bolt a redémarré.

```
05 04 00 08 0a 06 08 06 10 9b d5 05        champ 1 → { 1 : 6, 2 : 92827 ms }
```

(5,4) est arrivé 0,3 s environ après chaque début de musique (4,8) relevé.

**Pannes 📖.** Le Bolt peut envoyer (5,2). Le champ 1 contient un texte : `CONEXANT DSP CRASH` si la puce qui écoute « OK Google » a planté, ou un texte commençant par `dsp/` pour le processeur audio. Il peut être vide après un arrêt anormal.

## 10. Liste complète des messages

Champs lus dans les tables du firmware 📖. **Gras** = obligatoire, le reste est facultatif. « ent » = entier (les oui/non en font partie), « oct » = suite d'octets. Un « ? » signale un rôle inconnu.

### Du téléphone vers le Bolt

| Message | Champs | Rôle |
|---|---|---|
| (1,7) | 1 : fréquence ; 2 : débit ; 3 : son antérieur en ms | Réglages du son. **Ne pas envoyer** |
| (1,8) | aucun | Sans effet |
| (2,x) | — | Mise à jour. **Ne jamais envoyer** |
| (3,1) | 1 : ? ; 2 : heure | Demande d'informations ✅ |
| (4,2) | aucun nécessaire ; 2 à 6 : ? | Demande d'état ✅ |
| (4,14) | aucun | Demande de l'horloge interne |
| (4,15) | aucun | Demande d'état, réponse (4,16) |
| (5,5) | **1 : ent** | Active un journal texte que rien ne remplit. Inutile |
| (5,6), (5,7) | — | Trace interne. **Ne pas envoyer** |
| (8,1) | **1 : texte** ; 2 : oct | Nom Bluetooth. **Ne pas envoyer** |
| (8,5) | **1 : ent** | Mode appairage. **Ne pas envoyer** |
| (8,6) | **1 : 1 ou 0** ; 2 : ? | Micro ✅ |
| (8,11) | aucun | Demande d'ouvrir l'assistant du téléphone. Sans doute bloquée par un réglage du Bolt |
| (8,12) | **1 : 2** ; 2 : oct | Voyants ✅ |
| (8,13) | 1 : 1 ou 2 ; 2 : ? | Sons ✅ |
| (9,2) | 1 à 3 : ent | ? |
| (9,3) | aucun | Demande de capacités ✅ |
| (9,4) | 1 : musique ; 2 : mains-libres | **Écriture permanente** ✅ |
| (9,5) | aucun | Lecture de ces deux réglages ✅ |
| (11,1) | aucun | Test, simple trace |
| (11,2) | 1 : ent | Événement interne. **Ne pas envoyer** |
| (12,1) | **1 : ent** ; **2 : oct** | Écriture Bluetooth basse consommation (BLE). À éviter |
| (12,3) | **1 : ent** | Lecture BLE |
| (12,7) | 1 à 3 : ent | Actif seulement en BLE |

Toute autre commande est ignorée.

### Du Bolt vers le téléphone

| Message | Champs | Rôle |
|---|---|---|
| (1,2) | **1 : numéro du flux** ; 2 à 10 | Début de voix ✅ |
| (1,3) | **1 : ?** | Fin de voix ✅ |
| (1,4) | 1 : oct | Son ✅ |
| (1,9) | 1 : liste, 8 au plus | Bouton ✅ |
| (1,10) | 1 : temps en ms ; 2 : 1 | « OK Google » ✅ |
| (2,4), (2,6) | — | Mise à jour |
| (3,2) | voir ci-dessous | Informations de l'appareil ✅ |
| (4,3) | 2 : ? (vu 5) ; 3 : pourcentage ❓ ; 4 à 6 : ? | État de l'alimentation ✅ |
| (4,8) | 1 : ent (vu 1) | Début de musique ✅ |
| (4,9) | aucun | Fin de musique ✅ |
| (4,13) | **1 : ent** | Horloge interne |
| (4,16) | 1 : ent | Réponse à (4,15) |
| (5,1) | **1 : texte** ; **2 : ent** | Journal texte |
| (5,2) | 1 : texte ; 2 à 7 : données | Panne |
| (5,4) | 1 : liste de { **1 : ent** ; **2 : temps en ms** } | Diagnostic daté ✅ |
| (5,8) | 1 à 3 : ent ; 4 : oct | Trace interne |
| (8,3) | **1 : ent** | ? |
| (9,2) | 1 : ent (vu 0) ; 2, 3 : ? | Capacités ✅ |
| (9,4) | 1 : musique ; 2 : mains-libres | Réponse à (9,5) ✅ |
| (12,2), (12,4), (12,5), (12,6) | — | Services BLE |

Cinq messages existent dans le code sans qu'aucun appel direct ait été trouvé : (1,6), (4,5), (4,7), (4,12) et (5,9). Ils ne sortent probablement jamais.

**Détail de (3,2)** : 4 = version ; 5 = numéro de série ; 8 = adresse Bluetooth en trois morceaux ; 9 = version détaillée. Présents aussi, de rôle inconnu : 1, 2, 12, 15, 16, 17 et 19. Les champs 6, 7, 10, 11, 13, 14 et 18 sont prévus mais n'ont jamais été vus.

## 11. Exemple : poser une question avec le bouton

| Sens | Message | Étape |
|---|---|---|
| ← | `01 09 00 04 0a 02 01 02` | Appui sur le bouton |
| ← | `01 09 00 05 0a 03 18 19 1b` | Maintenu 0,5 s |
| → | `08 06 00 02 08 01` | Ouvrir le micro |
| ← voix | (1,2), puis (1,4) toutes les 8 ms | La question |
| → | `08 0d 00 02 08 01` | Son de début, facultatif |
| → | `08 06 00 02 08 00` | Fin de la question |
| ← voix | (1,3) | Micro fermé |
| → | `08 0d 00 02 08 02` | Son de fin, facultatif |
| | | La réponse est jouée comme un son ordinaire du téléphone |

## 12. Ce qui reste inconnu

- Le sens des champs marqués « ? ».
- La poignée de main minimale.
- L'ordre physique des LED et le rendu exact de chaque animation.
- Le comportement d'un autre exemplaire ou d'une autre version du firmware : tout vient d'un seul Bolt en 0.5.34.
- Le dialogue en Bluetooth basse consommation, non étudié. Ne rien y écrire.
