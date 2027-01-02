# Roav Bolt Next pour Android

[English](README.md)

Une appli qui redonne une utilité à l'Anker Roav Bolt (R5360) : dites « OK Google » ou maintenez son bouton, posez votre question, et Gemini répond à voix haute. L'appli est en français si le téléphone est en français, en anglais sinon.

Projet personnel, sans lien avec Anker ni Google.

## Ce qu'elle fait

- Se connecte au Bolt en Bluetooth, toute seule si vous le voulez.
- Envoie votre question à Gemini et joue la réponse. Celle-ci se met en pause quand une autre appli parle, le guidage par exemple, et s'arrête quand un appel arrive.
- Bouton du Bolt : maintenir 0,5 s pour parler, un appui pour faire taire Gemini, deux appuis pour couper ou rétablir le micro.
- Actions par la voix, chacune avec une autorisation que vous pouvez refuser : lancer la navigation (Google Maps ou Waze), commander la musique, appeler un contact, lire votre position, consulter l'agenda ou y ajouter un rendez-vous.
- Retient où vous êtes garé quand la liaison avec le Bolt se coupe, et ouvre l'itinéraire à pied pour y retourner.
- Commande les voyants et les sons du Bolt.
- Mode clair, sombre ou automatique, dans **Réglages > Apparence**.
- Onglet **Développement** : journal, test guidé, outils de diagnostic.

C'est une version préliminaire : elle ne permet pas encore de lire ou d'envoyer des messages, de créer des rappels, ni de se passer de Gemini.

## Installer

Il faut Android 12 ou plus, le Bolt et une clé d'API de [Google AI Studio](https://aistudio.google.com/).

1. Installer l'APK depuis la [page Releases](../../../releases), ou le compiler (voir plus bas).
2. Appairer le Bolt dans les réglages Bluetooth du téléphone.
3. Ouvrir l'appli : la mise en route guide à travers le Bluetooth, le choix du Bolt, l'appli **Google** du téléphone, la clé Gemini, une première question et les fonctions en option. Elle se relance depuis **Aide**.
4. Ne pas passer l'étape de l'appli Google : avec l'autorisation « Appareils à proximité », elle peut prendre la connexion du Bolt.
5. Voiture à l'arrêt, lancer **Développement > Diagnostic > Lancer le test**.

### Actions par la voix

Elles sont dans **Réglages > Actions par la voix**, où vous pouvez aussi toutes les couper.

| Vous dites | Ce qu'il faut |
|---|---|
| « Emmène-moi à la maison » | L'affichage par-dessus les autres applis, et l'adresse de la maison dans les réglages. Téléphone verrouillé : déverrouillez-le pour ouvrir la carte. |
| « Mets du Daft Punk » | Une appli de musique choisie dans les réglages. Certaines applis refusent d'être commandées : elles s'ouvrent alors à l'écran. |
| « Appelle Marie » | Le répertoire et le téléphone. L'appli n'appelle jamais un nom seulement ressemblant. |
| « Où suis-je ? » | La position précise. Si le Bolt se connecte tout seul, choisissez « Toujours autoriser ». La météo et les commerces demandent aussi la **Recherche Google**, dans les réglages Gemini. |
| « Qu'ai-je demain ? » | L'agenda. Les rendez-vous peuvent être ajoutés, pas modifiés ni supprimés. |

**Android refuse, « paramètre restreint » ?** C'est normal pour une appli installée hors du Play Store. Ouvrez la fiche Android de l'appli, touchez ⋮ en haut à droite, puis **Autoriser les paramètres restreints**.

**Deux réponses après « OK Google » ?** L'assistant du téléphone vous a entendu aussi. Utilisez le bouton du Bolt, ou désactivez la détection « Hey Google » du téléphone : le Bolt reconnaît ces mots lui-même.

**Pas de son par la prise jack ?** Sur le Bolt de ce projet, la musique et le mains-libres étaient désactivés. Les **Outils avancés** permettent de les activer. C'est un **réglage permanent, écrit dans le Bolt**, qui redémarre ensuite.

Ne pas maintenir le bouton 12 secondes : cela réinitialise le Bolt.

## Ce qui a été essayé

Le micro, « OK Google », le bouton, les sons du Bolt et les réponses de Gemini ont marché sur un vrai Bolt, avec une autre version, plus complète, de l'appli. Cette version préliminaire, y compris la mise en route, les actions par la voix et la voiture garée, n'a été vérifiée qu'en simulation. Essayez d'abord les actions par la voix à l'arrêt. À utiliser à vos risques.

## Vie privée

- Vos questions sont envoyées à Google sous forme de son. Avec l'offre gratuite, Google peut s'en servir pour améliorer ses produits.
- Votre répertoire et les adresses de la maison et du travail ne sont pas envoyés à Gemini. Le nom que vous prononcez l'est, comme le reste de la question. L'adresse d'un trajet est donnée à l'appli de navigation.
- Votre position n'est lue que si une question en a besoin, puis envoyée à Google. De même pour les rendez-vous de la période demandée. La liste des lieux au nom difficile est envoyée avec vos questions.
- L'endroit où vous êtes garé reste dans le téléphone tant que vous ne demandez pas l'itinéraire.
- La clé d'API est chiffrée sur le téléphone et n'est jamais écrite dans le journal.
- Vos questions ne sont pas enregistrées sur le téléphone. Pour chercher un problème de son, vous pouvez activer l'enregistrement dans **Développement > Diagnostic > Enregistrements** ; les fichiers sont alors effacés après 7 jours, un délai réglable.

## Compiler

Ouvrir ce dossier dans Android Studio avec le SDK 35, ou lancer `./gradlew :app:assembleDebug`. Refuser « AGP Upgrade Assistant ». Tests : `./gradlew :core:test`.

- `core` : protocole du Bolt, décodeur audio SBC, session Gemini. Sans dépendance à Android.
- `app` : écrans, Bluetooth, son.
- Chaque texte est écrit `tr("français", "English")` (voir `core/.../Lang.kt`). Pour essayer l'autre langue, changez celle de l'appli dans les réglages d'Android (Android 13 ou plus).

Publié sous licence [GNU GPL v3](../LICENSE).

Le protocole vient de l'observation des échanges Bluetooth et de la lecture d'une sauvegarde du firmware du Bolt. L'appli bloque les messages de mise à jour du firmware (groupe 2) et les réglages permanents connus dans son outil d'envoi libre.
