# Cirrova

Cirrova affiche un ou plusieurs clouds et serveurs de fichiers comme des lecteurs dans « Ce PC », sous Windows 10 et 11
(64 bits). Chaque lecteur a sa lettre, son nom et son propre compte. La liste est dans [Services](#services).

## Installer

1. Télécharge `Cirrova-Installateur-….exe` depuis la [dernière version](https://github.com/UniversalOverrun/cirrova/releases/latest).
2. Lance-le. Windows peut afficher « Windows a protégé votre ordinateur », car l'installateur n'a pas de certificat
   d'éditeur payant : clique « Informations complémentaires », puis « Exécuter quand même ».
3. Accepte la demande d'autorisation si elle apparaît. Elle sert une seule fois, à installer le pilote
   [WinFsp](https://winfsp.dev/) ou à retirer une version de Cirrova d'avant l'installateur.
4. Choisis les raccourcis (menu Démarrer, Bureau) et le dossier d'installation. Program Files et les lecteurs réseau
   sont refusés : les mises à jour automatiques n'y marcheraient pas. Pour changer d'avis plus tard, relance l'installateur.
5. Au premier lancement, ajoute ton lecteur : service, compte et lettre.

Si Cirrova est déjà installé, tes lecteurs, tes clés et ton cache sont conservés.

Pour désinstaller : Paramètres de Windows > Applications. Tes fichiers dans le cloud ne sont jamais touchés.

## Services

| Service | Ce qu'il faut | Corbeille et anciennes versions |
|---|---|---|
| OVHcloud, Storj, Backblaze B2, Amazon S3, autre S3 (Wasabi, Scaleway…) | clés S3, bucket | oui, avec le versioning activé sur le bucket |
| Google Cloud Storage | clés HMAC, bucket | non |
| Azure Blob Storage | nom et clé du compte de stockage | non |
| Google Drive | ton propre accès Google : [comment le créer](GOOGLE-DRIVE.md) | non, utilise celles du site |
| OneDrive, Dropbox, Box | connexion dans le navigateur, qui demande d'autoriser « rclone », le moteur de Cirrova | non, utilise celles du site |
| SFTP | adresse, utilisateur, mot de passe ou fichier de clé | non |
| FTP, FTPS | adresse, utilisateur, mot de passe | non |
| WebDAV (Nextcloud, ownCloud, autre) | adresse, utilisateur, mot de passe | non |
| SMB (NAS, partage Windows) | adresse, utilisateur, mot de passe | non |

L'historique, la liste des PC et les verrous marchent avec tous ces services, dès que les PC ouvrent le même dossier de départ.
Hors S3, les changements faits ailleurs peuvent mettre plus de temps à apparaître ; « Forcer la synchro » les montre tout de suite.
Un FTP sans chiffrement envoie le mot de passe en clair : à garder pour un réseau de confiance.

Pas prévus : OpenStack Swift (les mêmes espaces s'ouvrent en S3), NFS (le moteur n'a pas de client NFS), les sites
SharePoint, et ce qui n'est pas un espace de fichiers (calendriers, contacts, bases de données, Git, LDAP…).

## Mises à jour

Cirrova cherche les nouvelles versions sur cette page et les installe seul, sans demande d'administrateur.
Clic droit sur l'icône près de l'horloge > Options > « Mises à jour… » pour :

- activer ou désactiver les mises à jour automatiques ;
- les autoriser à tout moment, ou seulement certains jours et dans une ou plusieurs plages horaires
  (une plage peut passer minuit, par exemple de 22:00 à 06:00) ;
- rechercher une version tout de suite, même hors des plages.

Le PC doit être allumé et Cirrova lancé pendant la plage. Une mise à jour automatique attend la fin des envois
et des fichiers en cours d'utilisation, prévient 60 secondes avant, et peut être reportée de 4 heures.
Les lecteurs sont coupés quelques secondes, puis reviennent.

Chaque annonce de version est signée. Cirrova refuse une version dont la signature ou l'empreinte ne correspond pas.

## Fonctions

- Historique de synchro commun à tes PC, corbeille du cloud et anciennes versions des fichiers (avec le versioning
  activé sur le bucket).
- Un fichier utilisé sur un PC est en lecture seule sur les autres : il s'ouvre, mais ne peut être ni modifié, ni
  renommé, ni supprimé. Sont détectés les documents ouverts dans Office ou LibreOffice, les places ouvertes dans Roblox Studio, et tout fichier modifié depuis
  moins de 5 minutes. Il faut environ 40 secondes pour que les autres PC le sachent : deux ouvertures presque
  simultanées passent, avec une alerte. Désactivable dans Options.
- Liste des PC, historique et verrous marchent entre tous les PC qui ont au moins un bucket en commun, même si
  l'un montre un seul bucket et l'autre « (tous les buckets) ».
- Icônes d'état dans l'Explorateur, en option.
- Les envois interrompus reprennent au prochain démarrage.

## Téléphone Android

Cirrova existe aussi pour Android : mêmes lecteurs, même historique, mêmes verrous. Télécharge la version « Cirrova Android » la plus
récente sur la [page des versions](https://github.com/UniversalOverrun/cirrova/releases). Installation et différences : [android/README.md](android/README.md).

## Où sont les choses

- Appli : `%LOCALAPPDATA%\Programs\Cirrova`, sauf si tu as choisi un autre dossier
- Réglages et journaux : `%APPDATA%\Cirrova`
- Clés S3 : Gestionnaire d'identification de Windows, une entrée par lecteur (`Cirrova:S3:…`)
- Autres comptes : un fichier chiffré par lecteur dans `%APPDATA%\Cirrova\comptes`, dont le mot de passe est dans le
  Gestionnaire d'identification (`Cirrova:Compte:…`)
- Dans chaque bucket ou dossier de départ : un dossier interne `.cirrova` (historique, verrous, fiche de chaque PC), masqué dans le lecteur

## Fabriquer

Sous Linux, avec le SDK .NET 8 de Microsoft et NSIS : `outils/fabriquer.sh 0.4.0 sortie`.
GitHub Actions fait la même chose à chaque envoi de code et essaie l'installateur sur Windows.

Pour publier : augmente `<Version>` dans `source/Cirrova.csproj`, complète `NOUVEAUTES.md`, puis, dans l'onglet
Actions > Cirrova, clique « Run workflow ». La publication utilise le secret `CLE_MISE_A_JOUR`, qui va avec
`source/cle-publique.pem`.

## Logiciels utilisés

[rclone](https://rclone.org/) et [WinFsp - Windows File System Proxy](https://github.com/winfsp/winfsp),
Copyright (C) Bill Zissimopoulos. Voir `installateur/LICENCES-TIERS.txt`.
