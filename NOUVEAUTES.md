# Nouveautés de Cirrova

## 0.4.3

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
