param([string]$Installateur)
. "$PSScriptRoot\Commun.ps1"

Verifie 'installation sans fenêtre' ((Installer $Installateur) -eq 0)
Verifie 'exe installé' (Test-Path $Exe)
Verifie 'par défaut : raccourci du menu Démarrer, pas sur le Bureau' ((Test-Path $Lien) -and -not (Test-Path $Bureau))
$v = (Get-ItemProperty $Cle).DisplayVersion
Verifie "version déclarée à Windows ($v) identique à l'exe" ($v -eq (VersionInstallee))
Verifie "l'appli n'est pas lancée par une installation sans fenêtre" (-not (Lance))

EcrireConfig @{ Actives = $true }
Start-Process $Exe
Verifie "l'appli démarre" (Attendre 30 { (AuDemarrage) })
Start-Sleep 5
Verifie "l'appli reste ouverte" (Lance)
$deuxieme = Start-Process $Exe -PassThru
Verifie 'une deuxième copie se ferme toute seule' ($deuxieme.WaitForExit(15000))
Verifie 'la première copie reste ouverte' (Lance)
Verifie 'réinstallation appli ouverte : elle est fermée proprement' ((Installer $Installateur) -eq 0)
Verifie "l'ancienne copie est fermée" (Attendre 10 { -not (Lance) })
Verifie 'pas de copie oubliée' (-not (Get-ChildItem $Dossier -Filter 'Cirrova.*.exe'))

$p = Start-Process $Exe -ArgumentList '--preparer-admin' -Wait -PassThru
Verifie 'WinFsp téléchargé, vérifié et installé' ($p.ExitCode -eq 0 -and (Get-ItemProperty 'HKLM:\SOFTWARE\WOW6432Node\WinFsp').InstallDir)

# Dossiers refusés, sans rien modifier.
Verifie 'Program Files refusé' ((Installer $Installateur "/D=$env:ProgramFiles\Cirrova") -eq 5)
Verifie 'lecteur réseau refusé' ((Installer $Installateur '/D=\\localhost\C$\Cirrova') -eq 5)
Verifie "l'installation existante est intacte" ((Test-Path $Exe) -and (Get-ItemProperty $Cle).InstallLocation -eq $Dossier)

# Autre dossier (avec une espace), raccourcis inversés : l'ancienne copie est retirée.
$autre = 'C:\Mes applis\Cirrova'
New-Item -ItemType Directory $autre | Out-Null
Set-Content "$autre\Cirrova-photos.exe" 'fichier personnel'
Verifie 'installation dans un autre dossier' ((Installer $Installateur "/MENU=0 /BUREAU=1 /D=$autre") -eq 0 -and (Test-Path "$autre\Cirrova.exe"))
Verifie 'ancien dossier retiré' (-not (Test-Path $Dossier))
Verifie 'raccourci du Bureau vers le nouveau dossier' ((Cible $Bureau) -eq "$autre\Cirrova.exe")
Verifie 'raccourci du menu Démarrer retiré' (-not (Test-Path $Lien))
Verifie 'lancement avec Windows vers le nouveau dossier' ((AuDemarrage) -eq "`"$autre\Cirrova.exe`"")
Remove-Item $Bureau
Verifie 'réinstallation simple : même dossier' ((Installer $Installateur) -eq 0 -and (Test-Path "$autre\Cirrova.exe") -and -not (Test-Path $Dossier))
Verifie 'réinstallation simple : aucun raccourci retiré ne revient' (-not (Test-Path $Lien) -and -not (Test-Path $Bureau))
Verifie 'raccourci recréé sur demande' ((Installer $Installateur '/MENU=1') -eq 0 -and (Cible $Lien) -eq "$autre\Cirrova.exe")
$Dossier = $autre

Start-Process (Join-Path $Dossier 'Desinstaller.exe') -ArgumentList '/S' -Wait
Verifie 'désinstallation : appli retirée' (Attendre 60 { -not (Test-Path "$Dossier\Desinstaller.exe") -and -not (Test-Path "$Dossier\Cirrova.exe") })
Verifie 'désinstallation : fichiers personnels conservés' (Test-Path "$Dossier\Cirrova-photos.exe")
Verifie 'désinstallation : raccourci et déclaration retirés' (Attendre 10 { -not (Test-Path $Lien) -and -not (Test-Path $Cle) })
Verifie 'désinstallation : plus de lancement avec Windows' (-not (AuDemarrage))
Verifie 'désinstallation : réglages conservés' (Test-Path (Join-Path $env:APPDATA 'Cirrova\config.json'))
