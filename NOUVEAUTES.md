# Nouveautés de Cirrova

## 0.5.2

- OneDrive : sur un compte sans dossier de départ, ce PC ne pouvait pas se signaler (« directory not found »), ni partager son historique et ses verrous. C'est corrigé.
- Fenêtre d'état : la liste des PC indique « En ligne » ou « Hors ligne depuis… ». Les PC éteints sont en gris, en bas de la liste. Un PC éteint passe hors ligne au bout d'une douzaine de minutes. Pour un téléphone, qui ne se signale que quand on s'en sert, c'est « Pas utilisé depuis… ».

## 0.5.1

- Ajout d'un lecteur : la liste ne propose plus les lettres déjà utilisées sur ce PC, que ce soit par un disque, une clé USB ou un lecteur réseau, même déconnecté. La première lettre libre est choisie d'office.
- Si la lettre d'un lecteur est prise au moment de le monter, par exemple par une clé USB, le montage est interrompu sans toucher à l'autre lecteur. Cirrova dit ce qui occupe la lettre et propose d'en choisir une autre ou de réessayer. Au démarrage de Windows, une simple bulle prévient et les autres lecteurs se montent normalement.

## 0.5.0

- Nouveaux services : Google Drive, OneDrive, Dropbox, Box, Azure Blob Storage, SFTP, FTP et FTPS, WebDAV (Nextcloud, ownCloud…) et SMB (NAS, partage Windows). Backblaze B2, Amazon S3 et Google Cloud Storage ont leur propre choix dans la liste. Tes lecteurs actuels ne changent pas.
- L'historique, la liste des PC et les verrous marchent aussi avec ces services. La corbeille et les anciennes versions restent réservées aux services S3 qui les proposent : ailleurs, Cirrova le dit au lieu d'afficher une liste vide.
- Google Drive demande de créer son propre accès, gratuit : https://github.com/UniversalOverrun/cirrova/blob/main/GOOGLE-DRIVE.md
- SFTP : l'identité du serveur est retenue à la première connexion. Si elle change, Cirrova refuse de se connecter et le dit.

## 0.4.5

- Nouvelle adresse des mises à jour : https://github.com/UniversalOverrun/cirrova. Les versions précédentes y sont redirigées par GitHub.
- « Rechercher une mise à jour » ne répond plus « Tu as déjà la dernière version » quand l'adresse des versions est introuvable : l'erreur est affichée.
- Lancer Cirrova alors qu'il est déjà ouvert affichait un message qui, tant qu'il restait à l'écran, bloquait les mises à jour. Une simple bulle le signale maintenant.

## 0.4.4

- Changer le réglage du bucket d'un lecteur, par exemple pour « (tous les buckets) », ne fait plus disparaître l'historique de ce PC chez les autres. L'historique déjà retiré du cloud est renvoyé.
- Une place ouverte dans Roblox Studio reste en lecture seule sur les autres PC jusqu'à la fermeture de Studio, et non plus 5 minutes après l'enregistrement.
- L'historique montre aussi les dossiers créés, supprimés et renommés.
- La fenêtre d'état ne signale des clés différentes que si deux PC en ont de différentes pour un même lecteur.

## 0.4.3

- Un fichier utilisé sur un PC est maintenant bloqué en lecture seule sur les autres : il s'ouvre, mais ne peut être ni modifié, ni renommé, ni supprimé. Il se libère environ 40 secondes après la fermeture d'un document Office non modifié, et environ 5 minutes après le dernier envoi d'un fichier modifié. Options > « Verrou entre PC » pour désactiver.
- Les documents ouverts dans Office et les fichiers modifiés n'étaient jamais signalés aux autres PC, et l'icône d'envoi ne s'affichait pas : Cirrova les cherchait au mauvais endroit du cache. C'est corrigé.
- Fichiers en attente d'envoi : ils pouvaient rester dans le cache sans jamais partir après une mise à jour ou un changement de clé. Le dossier du cache garde maintenant le même nom, et les fichiers restés dans un ancien dossier sont envoyés au démarrage. Si le cloud a une version plus récente, elle n'est pas écrasée : l'autre est ajoutée à côté, avec « (récupéré …) » dans son nom.
- Un fichier supprimé ou renommé ne garde plus son ancien nom verrouillé.
- Fichier « fantôme » : un fichier supprimé pendant qu'il était ouvert pouvait rester bloqué, absent du dossier mais refusé à la création (« existe déjà »). C'est corrigé. Une trace laissée par une ancienne version est mise de côté au démarrage dans le dossier `vfsSetAside` du cache, sans être effacée.

## 0.4.2

- Un lecteur réglé sur « (tous les buckets) » partage maintenant la liste des PC, l'historique et les verrous. Deux PC se voient dès qu'ils ont un bucket en commun, même avec des réglages différents. Mets à jour tous tes PC.
- Un PC apparaît chez les autres dès qu'il connecte un lecteur, et la liste s'actualise toute seule. Si un PC ne peut pas se signaler, la fenêtre d'état dit pourquoi.
- L'historique partagé est envoyé jour par jour, au lieu de renvoyer tout le journal à chaque fois.
- Dossiers vides supprimés ou renommés qui revenaient au bout de quelques minutes : ils disparaissent maintenant aussi du cloud.
- Un nouveau dossier vide est enregistré dans le cloud : il reste après un redémarrage et apparaît sur les autres PC. Mets à jour tous tes PC, car une version plus ancienne ne sait pas supprimer ces dossiers.

## 0.4.1

- L'installateur permet de choisir le dossier d'installation. Un dossier protégé par Windows (Program Files) ou un lecteur réseau est refusé, car les mises à jour automatiques n'y marcheraient pas.
- Raccourcis au choix : menu Démarrer et Bureau.
- Les mises à jour automatiques gardent le dossier et les raccourcis choisis.

## 0.4.0

- Un vrai installateur : un seul fichier à lancer, sans droits administrateur sauf pour le pilote WinFsp. Désinstallation depuis les Paramètres de Windows.
- Mises à jour automatiques depuis GitHub. Chaque version est signée et vérifiée avant d'être installée.
- Options > « Mises à jour… » : activer ou désactiver, choisir les jours et une ou plusieurs plages horaires.
- Une mise à jour attend la fin des envois, prévient 60 secondes avant, et peut être reportée de 4 heures.
- Fichiers vidés à 0 octet ou revenus à une ancienne version : Cirrova contient maintenant un rclone corrigé. Remplacer un fichier par renommage n'est plus perdu. Si un autre programme tient l'original ouvert, Windows refuse le remplacement et l'original reste intact.
- Fichiers supprimés qui revenaient : une liste du cloud commencée avant une suppression ne peut plus l'annuler.
