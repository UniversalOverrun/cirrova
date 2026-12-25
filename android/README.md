# Cirrova pour Android

Ouvre sur un téléphone Android (10 et plus) les mêmes clouds que Cirrova pour Windows : mêmes services, même historique, mêmes verrous.

## Installer

1. Sur le téléphone, télécharge `Cirrova-Android-….apk` depuis la [page des versions](https://github.com/UniversalOverrun/cirrova/releases) :
   prends la version « Cirrova Android » la plus récente.
2. Touche le fichier. Android demande d'autoriser l'appli qui l'ouvre à « installer des applis inconnues » : autorise, puis « Installer ».
   Si Play Protect affiche « Appli non reconnue », choisis « Plus de détails », puis « Installer quand même ».
3. Si Cirrova est déjà installé, ne le désinstalle pas : la nouvelle version s'installe par-dessus et garde tes lecteurs, tes clés et tes réglages.
4. Au premier lancement, ajoute ton lecteur : menu ⋮ > « Ajouter un lecteur », puis le service et ton compte. La liste des services est dans le [README principal](../README.md#services).

## Utiliser

- **Envoyer** : bouton « + », ou « Partager » depuis une autre appli > Cirrova. Les derniers dossiers utilisés sont proposés en premier.
- **Ouvrir** : touche un fichier. Si plusieurs applis sont possibles, Cirrova demande laquelle ; coche « Toujours utiliser cette appli » pour
  retenir ton choix pour cette extension. « Ouvrir avec… » permet d'en changer. S'il est modifié par une autre appli, il repart tout seul vers le cloud.
- **Copier, déplacer ou supprimer plusieurs éléments** : appui long sur le premier, touche les autres, puis choisis l'action en bas.
- **Ouvrir avec, partager, enregistrer sur le téléphone, renommer, anciennes versions** : bouton « ⋮ » à droite de la ligne.
- **Corbeille, historique, état de la synchro, options** : menu ⋮.
- Les lecteurs apparaissent aussi dans l'appli Fichiers d'Android et dans les sélecteurs de fichiers des autres applis.
  « Mes fichiers » de Samsung n'affiche pas les clouds des autres applis.

## Différences avec Windows

- « Utilisé sur ce téléphone » veut dire : ouvert en écriture par une appli, ou modifié depuis moins de 5 minutes. Un document
  seulement affiché n'est pas signalé aux PC.
- Les verrous des autres sont relus quand Cirrova sert, et juste avant toute modification.
- Une mise à jour automatique s'installe seule à partir d'Android 12 si Cirrova a le droit d'installer des applis. Sinon, ou si
  Android demande une confirmation, elle est proposée dans une notification. Android choisit le moment exact dans la plage.

- Google Drive : le Client ID et le Client secret créés pour le PC servent aussi sur le téléphone. Voir [GOOGLE-DRIVE.md](../GOOGLE-DRIVE.md).
- SFTP, FTP et SMB : copier un fichier passe par le téléphone, donc consomme des données. Déplacer ou renommer se fait sur le serveur.
- SMB : seulement sur le réseau de ton NAS ou avec un VPN.

## Fabriquer

Avec le SDK et le NDK Android et Go (sans Gradle) : `CLE=ma-cle.jks MDP=… android/construire.sh Cirrova.apk`.
Les essais sont dans `tests/` : `essayer.sh` pilote un émulateur et un PC simulé qui partagent un cloud S3 puis un serveur SFTP local ; `moteur.sh` essaie sur un PC le code des autres services.

Les services autres que S3 passent par `moteur/` : rclone, réduit à ces services, que l'appli lance et interroge à l'intérieur du
téléphone. Les clouds S3 ne s'en servent pas.

Pour publier : augmente `versionName` et `versionCode` dans `AndroidManifest.xml`, complète `NOUVEAUTES.md`, puis, dans l'onglet
Actions > Cirrova Android, clique « Run workflow ». La publication utilise les secrets `CLE_ANDROID` (fichier de clé en base64) et
`MDP_ANDROID`. Une version signée avec une autre clé ne pourrait pas remplacer celles déjà installées : elle est refusée.
