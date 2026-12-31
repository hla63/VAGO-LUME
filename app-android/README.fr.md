# Roav Bolt Next pour Android

[English](README.md)

Une appli qui redonne une utilité à l'Anker Roav Bolt (R5360) : dites « OK Google » ou maintenez son bouton, posez votre question, et Gemini répond à voix haute. L'appli est en français si le téléphone est en français, en anglais sinon.

Projet personnel, sans lien avec Anker ni Google.

## Ce qu'elle fait

- Se connecte au Bolt en Bluetooth, toute seule si vous le voulez.
- Envoie votre question à Gemini et joue la réponse. Celle-ci se met en pause quand une autre appli parle, le guidage par exemple, et s'arrête quand un appel arrive.
- Bouton du Bolt : maintenir 0,5 s pour parler, un appui pour faire taire Gemini, deux appuis pour couper ou rétablir le micro.
- Commande les voyants et les sons du Bolt.
- Onglet **Développement** : journal, test guidé, outils de diagnostic.

C'est une version préliminaire : elle ne permet pas encore de téléphoner, de lancer la navigation, de commander la musique, ni d'utiliser les messages, le répertoire, l'agenda ou la position. Elle ne demande pas ces autorisations.

## Installer

Il faut Android 12 ou plus, le Bolt et une clé d'API de [Google AI Studio](https://aistudio.google.com/).

1. Installer l'APK depuis la [page Releases](../../../releases), ou le compiler (voir plus bas).
2. Appairer le Bolt dans les réglages Bluetooth du téléphone.
3. Dans l'appli, autoriser le Bluetooth. Dans **Réglages**, choisir le Bolt, activer **Répondre avec Gemini** et coller la clé.
4. Retirer à l'appli **Google** du téléphone l'autorisation « Appareils à proximité ». Sinon, elle prend la connexion du Bolt.
5. Voiture à l'arrêt, lancer **Développement > Diagnostic > Lancer le test**.

**Deux réponses après « OK Google » ?** L'assistant du téléphone vous a entendu aussi. Utilisez le bouton du Bolt, ou désactivez la détection « Hey Google » du téléphone : le Bolt reconnaît ces mots lui-même.

**Pas de son par la prise jack ?** Sur le Bolt de ce projet, la musique et le mains-libres étaient désactivés. Les **Outils avancés** permettent de les activer. C'est un **réglage permanent, écrit dans le Bolt**, qui redémarre ensuite.

Ne pas maintenir le bouton 12 secondes : cela réinitialise le Bolt.

## Ce qui a été essayé

Le micro, « OK Google », le bouton, les sons du Bolt et les réponses de Gemini ont marché sur un vrai Bolt, avec une version antérieure et plus complète de l'appli. Cette version préliminaire n'a été vérifiée qu'en simulation. À utiliser à vos risques.

## Vie privée

- Vos questions sont envoyées à Google sous forme de son. Avec l'offre gratuite, Google peut s'en servir pour améliorer ses produits.
- La clé d'API est chiffrée sur le téléphone et n'est jamais écrite dans le journal.
- Vos questions ne sont pas enregistrées sur le téléphone. Pour chercher un problème de son, vous pouvez activer l'enregistrement dans **Développement > Diagnostic > Enregistrements** ; les fichiers sont alors effacés après 7 jours, un délai réglable.

## Compiler

Ouvrir ce dossier dans Android Studio avec le SDK 35, ou lancer `./gradlew :app:assembleDebug`. Refuser « AGP Upgrade Assistant ». Tests : `./gradlew :core:test`.

- `core` : protocole du Bolt, décodeur audio SBC, session Gemini. Sans dépendance à Android.
- `app` : écrans, Bluetooth, son.
- Chaque texte est écrit `tr("français", "English")` (voir `core/.../Lang.kt`). Pour essayer l'autre langue, changez celle de l'appli dans les réglages d'Android (Android 13 ou plus).

Le protocole vient de l'observation des échanges Bluetooth et de la lecture d'une sauvegarde du firmware du Bolt. L'appli bloque les messages de mise à jour du firmware (groupe 2) et les réglages permanents connus dans son outil d'envoi libre.
