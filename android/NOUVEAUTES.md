# Nouveautés de Cirrova pour Android

## 0.5.2

- « Ouvrir avec… » montre toujours la liste des applis, au lieu d'ouvrir la même sans rien demander. « Toutes les applis » ajoute celles qui n'annoncent pas ce type de fichier.
- Le choix peut être retenu : coche « Toujours utiliser cette appli pour les fichiers .pdf » (ou une autre extension) avant de choisir l'appli. Pour changer, reviens dans « Ouvrir avec… » : prends une autre appli, ou « Oublier le choix ».
- Toucher un fichier ouvre l'appli retenue. Sans choix retenu, Cirrova demande dès que plusieurs applis sont possibles, y compris pour une ancienne version.

## 0.5.1

- Le téléphone se signale aux autres appareils, avec sa version, dès l'ouverture de l'appli et après une mise à jour, sans attendre. Il recommence toutes les 5 minutes tant que tu t'en sers, au lieu de 30.
- OneDrive : sur un compte sans dossier de départ, le téléphone ne pouvait pas se signaler, ni partager son historique et ses verrous. C'est corrigé.
- État de la synchro : chaque appareil est « En ligne », « Hors ligne depuis… » ou, pour un téléphone, « Pas utilisé depuis… ». Les PC éteints sont en gris, en bas de la liste.

## 0.5.0

- Nouveaux services, les mêmes que sur Windows : Google Drive, OneDrive, Dropbox, Box, Azure Blob Storage, SFTP, FTP et FTPS, WebDAV (Nextcloud, ownCloud…) et SMB (NAS, partage Windows). Backblaze B2, Amazon S3 et Google Cloud Storage ont leur propre choix dans la liste. Tes lecteurs actuels ne changent pas.
- Historique, liste des appareils et verrous marchent avec ces services, si tous tes appareils utilisent le même dossier de départ. La corbeille et les anciennes versions restent réservées aux services S3 qui les proposent : ailleurs, Cirrova le dit.
- Google Drive demande de créer son propre accès, gratuit : https://github.com/UniversalOverrun/cirrova/blob/main/GOOGLE-DRIVE.md
- SFTP : mot de passe ou fichier de clé. L'identité du serveur est retenue à la première connexion ; si elle change, Cirrova refuse et le dit.
- L'appli est plus lourde (environ 15 Mo de plus à télécharger), car elle contient maintenant le moteur rclone qui parle à ces services.

## 0.4.0

- Sélection de plusieurs fichiers et dossiers : appui long sur le premier, puis touche les autres. « Tout » prend tout le dossier. Le lot se copie, se déplace ou se supprime en une fois.
- Un élément refusé (utilisé sur un autre appareil, nom déjà pris) n'arrête pas les autres : la liste des refus s'affiche à la fin.
- Nouveau bouton « ⋮ » à droite de chaque ligne : ouvrir, partager, enregistrer sur le téléphone, renommer, anciennes versions… (l'ancien menu de l'appui long). Il est aussi dans « Plus… » quand un seul élément est sélectionné.
- « Copier vers… » : copie un fichier ou un dossier où tu veux dans le même lecteur.
- Copier un fichier pas encore envoyé dans le cloud est refusé avec une explication, au lieu de copier une ancienne version.
- Les suppressions, dossiers créés, renommages et copies faits sur le téléphone apparaissent en quelques secondes dans l'historique des PC, même si tu quittes l'appli aussitôt.

## 0.3.0

- Bouton « + » toujours visible : fichiers, photos et vidéos, appareil photo, nouveau dossier.
- Partage plus direct : tes derniers dossiers utilisés sont proposés en premier, et aussi dans la fenêtre « Partager » d'Android.
- Un lecteur réglé sur « (tous les buckets) » partage maintenant l'historique, la liste des appareils et les verrous avec les PC.
- Un fichier utilisé sur un autre appareil est en lecture seule sur le téléphone : il s'ouvre, mais ne peut être ni modifié, ni renommé, ni supprimé. Un fichier modifié sur le téléphone est en lecture seule sur les PC, jusqu'à 5 minutes après son envoi. Options pour désactiver.
- Si un fichier a changé dans le cloud pendant que tu le modifiais, rien n'est écrasé : ta version est ajoutée à côté, avec « (récupéré …) » dans son nom.
- L'historique montre les dossiers créés, supprimés et renommés.
- Mises à jour depuis GitHub. Options > « Mises à jour… » : activer ou désactiver, choisir les jours et une ou plusieurs plages horaires. Chaque version est vérifiée avant d'être installée.
- La fenêtre d'état s'actualise seule et dit pourquoi le téléphone n'a pas pu se signaler aux autres.
- Renommer un fichier pas encore envoyé, puis en créer un autre sous l'ancien nom, ne peut plus effacer le premier.
