# Brancher Google Drive à Cirrova

Google ferme en 2026 l'accès commun de rclone, le moteur de Cirrova
([annonce de rclone](https://forum.rclone.org/t/google-drive-and-google-photos-users-action-required/54005/)).
Chacun doit donc créer son propre accès. C'est gratuit, à faire une seule fois, et le même accès sert sur tous tes appareils.
Compte une dizaine de minutes, plutôt sur un ordinateur.

1. Ouvre la [console Google](https://console.cloud.google.com/) avec ton compte Google, puis crée un projet. Son nom est libre.
2. Dans la recherche, trouve **Google Drive API** et clique **Activer**.
3. Ouvre l'**écran de consentement OAuth** (« OAuth consent screen ») et clique **Commencer**. Mets un nom d'application, par
   exemple « Mon Drive », ton adresse e-mail, le type d'utilisateurs **Externe**, puis termine.
4. Menu **Accès aux données** (« Data access ») : clique « Ajouter ou supprimer des champs d'application », colle
   `https://www.googleapis.com/auth/drive` dans la zone d'ajout manuel, valide, puis **enregistre**.
5. Menu **Audience** : ajoute ton adresse e-mail dans les utilisateurs de test.
6. Menu **Clients** : crée un client OAuth de type **Application de bureau** (« Desktop app »). Google affiche un
   **Client ID** et un **Client secret** : garde-les, comme un mot de passe.
7. Retourne dans **Audience** et clique **Publier l'application**. Sans cette étape, Google coupe la connexion au bout d'une
   semaine. Si le bouton est grisé, Google veut une page d'accueil et une page de confidentialité : indique-les dans le menu
   **Branding** (une page GitHub Pages suffit), avec leur domaine, puis reviens ici.
8. Dans Cirrova, ajoute un lecteur **Google Drive**, colle le Client ID et le Client secret, puis clique **Se connecter…**.

Le navigateur s'ouvre. Google prévient que l'application n'est pas validée : c'est la tienne, tu peux donc choisir
« Paramètres avancés », puis continuer. Les noms des menus peuvent changer un peu ; la
[page de rclone](https://rclone.org/drive/#making-your-own-client-id) (en anglais) suit ces changements.

Les documents Google (Docs, Sheets, Slides) apparaissent comme des liens qui s'ouvrent dans le navigateur : ils n'ont pas de
fichier à télécharger.
