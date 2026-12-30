# Roav Bolt Next

[English](README.md)

**Redonnez vie à votre Anker Roav Bolt.** Le Roav Bolt (R5360) est un petit accessoire qui se branche sur la prise 12 V de la voiture, avec ses micros, un bouton et un anneau lumineux. Il était conçu pour parler à l'Assistant Google. Ce projet le relie à Gemini, grâce à une appli Android entièrement réécrite.

Dites « OK Google » ou maintenez le bouton, posez votre question et écoutez la réponse dans les haut-parleurs de la voiture.

![Les écrans Bolt, Réglages et Aide de l'appli](images/app-fr.png)

*Écrans de l'appli obtenus en simulation, avec un exemple de réponse.*

## Pourquoi ce projet

Google a supprimé la prise en charge du Roav Bolt dans l'Assistant Google ([premier article début 2025, en anglais](https://androidauthority.com/google-killing-assistant-car-accessories-3524663)), et Anker a abandonné le produit.

Ce dépôt est né d'un changement de téléphone. Il fallait appairer de nouveau le Bolt, mais depuis la fin de cette prise en charge, sa configuration d'origine ne peut plus aboutir sur un nouvel appareil. Un accessoire en parfait état était devenu inutilisable.

Roav Bolt Next se passe de cette configuration : l'appairage habituel dans les réglages Bluetooth d'Android suffit, et l'appli s'occupe du reste. Elle **redonne aussi son usage au bouton du Bolt** : parler, faire taire la réponse, couper le micro.

## Ce que fait l'appli

- Elle se connecte au Bolt en Bluetooth, toute seule si vous le voulez.
- Elle écoute par les micros du Bolt, envoie votre question à Gemini et joue la réponse.
- Elle accepte les questions de suite pendant 90 secondes.
- Elle indique ce qui se passe avec les voyants et les sons du Bolt.
- Elle vérifie chaque fonction avec un test guidé.
- Elle est en français ou en anglais, selon la langue du téléphone.

| Bouton du Bolt | Action |
|---|---|
| Maintenir 0,5 s | Parler à Gemini |
| Un appui | Faire taire la réponse |
| Deux appuis | Couper ou rétablir le micro |

C'est une version préliminaire : elle ne permet pas encore de téléphoner, de lancer la navigation, de commander la musique, ni d'utiliser les messages, le répertoire, l'agenda ou la position.

## Pour commencer

Il faut Android 12 ou plus, un Roav Bolt et une clé d'API Gemini de [Google AI Studio](https://aistudio.google.com/).

1. Téléchargez l'APK sur la [page Releases](../../releases) et installez-le.
2. Appairez le Bolt dans les réglages Bluetooth du téléphone.
3. Ouvrez l'appli, autorisez le Bluetooth, choisissez le Bolt et collez votre clé dans **Réglages**.

Le [guide de l'appli](app-android/README.fr.md) donne la marche à suivre complète, y compris si la prise jack reste muette, et explique ce que deviennent vos données. Ne maintenez pas le bouton du Bolt 12 secondes : cela le réinitialise.

### Éviter les conflits avec le téléphone

- **Retirez à l'appli Google du téléphone l'autorisation « Appareils à proximité ».** Sinon, elle peut prendre la connexion du Bolt. Dans les réglages d'Android : **Applis > Google > Autorisations > Appareils à proximité > Ne pas autoriser**.
- **« OK Google » peut aussi réveiller l'assistant du téléphone**, et vous obtenez alors deux réponses. Utilisez plutôt le bouton du Bolt, ou désactivez la détection « Hey Google » dans les réglages de l'assistant du téléphone. Le Bolt reconnaît ces mots lui-même : il n'a pas besoin de la détection du téléphone.

Le nom des menus change d'un téléphone à l'autre.

**Pourquoi l'appli Google gêne.** Le Bolt n'accepte qu'une appli à la fois. Il communique par deux canaux Bluetooth : un pour les commandes (bouton, voyants), un pour votre voix. L'appli Google sait encore les utiliser, puisque c'était son rôle à l'origine. Quand elle a l'autorisation « Appareils à proximité » :

1. Le Bolt s'allume et se connecte au téléphone.
2. L'appli Google prend les deux canaux.
3. Roav Bolt Next les trouve occupés : pas de bouton, pas de micro, pas de Gemini.

Comme Google a arrêté le service, son appli garde la place sans rien en faire. Sans cette autorisation, elle ne peut plus se connecter au Bolt, et les canaux restent libres. C'est ce qui a été constaté sur le Bolt de ce projet : une fois l'autorisation retirée, la connexion a marché et Gemini a répondu.

## Comment il a été fait

Le protocole du Bolt n'a jamais été documenté officiellement. Il a été retrouvé avec l'aide de Claude, l'IA d'Anthropic, en trois étapes :

1. **[Sauvegarder le firmware](#récupérer-le-firmware)**, en lisant la puce du Bolt par des fils soudés sur sa carte.
2. **Comprendre le protocole**, en observant les échanges Bluetooth et en lisant cette sauvegarde : bouton, mot-clé, micro, voyants et sons. Le résultat est dans la **[documentation du protocole](PROTOCOLE-ROAV-BOLT.md)**.
3. **Écrire l'appli**, avec sa propre liaison Bluetooth, son décodeur audio et sa session Gemini.

L'appli ne remplace pas le firmware du Bolt, et il n'est pas nécessaire d'ouvrir le Bolt pour s'en servir.

## Récupérer le firmware

Ce n'est pas nécessaire pour utiliser l'appli. Ces fichiers s'adressent à ceux qui veulent sauvegarder ou étudier leur propre Bolt :

- **[Procédure pas à pas](SAUVEGARDE-FIRMWARE-ROAV-BOLT.md)** : outils, ordre de mise sous tension, commandes, sauvegarde des réglages et dépannage.
- **[Schéma de câblage](<Cablage-Roav-Bolt-SeenGreat (1).png>)** : comment relier la carte du Bolt à l'adaptateur USB.
- **[Carte des registres](Roav-Bolt-register-map.pdf)** (PDF, en anglais) : les réglages internes du Bolt, décodés en partie d'après la sauvegarde.

La procédure ne fait que lire le Bolt et n'y écrit rien. Il faut en revanche l'ouvrir et souder des fils sur sa carte, à vos risques.

## Ce que contient ce dépôt

| Fichier | Contenu |
|---|---|
| [`app-android`](app-android/README.fr.md) | Code source de l'appli, et comment la compiler |
| [`PROTOCOLE-ROAV-BOLT.md`](PROTOCOLE-ROAV-BOLT.md) | Le protocole Bluetooth du Bolt : connexion, messages, et ce qu'il ne faut jamais envoyer |
| [`SAUVEGARDE-FIRMWARE-ROAV-BOLT.md`](SAUVEGARDE-FIRMWARE-ROAV-BOLT.md) | Comment sauvegarder le firmware, pas à pas |
| [`Cablage-Roav-Bolt-SeenGreat (1).png`](<Cablage-Roav-Bolt-SeenGreat (1).png>) | Schéma de câblage pour la sauvegarde |
| [`Roav-Bolt-register-map.pdf`](Roav-Bolt-register-map.pdf) | Carte des réglages internes du Bolt, décodée en partie (en anglais) |

Le firmware lui-même n'est pas publié ici : il appartient à son propriétaire.

## Où en est le projet

Le micro, « OK Google », le bouton, les sons du Bolt et les réponses de Gemini ont marché sur un vrai Bolt, avec une version antérieure et plus complète de l'appli. La version publiée ici n'a été vérifiée qu'en simulation. Si vous l'essayez, ouvrez une [issue](../../issues) pour dire ce qui marche et ce qui ne marche pas.

Projet personnel, sans lien avec Anker ni Google. À utiliser à vos risques.
