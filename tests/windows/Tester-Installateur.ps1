param([string]$Installateur)
. "$PSScriptRoot\Commun.ps1"

Verifie 'installation sans fenêtre' ((Installer $Installateur) -eq 0)
Verifie 'exe installé' (Test-Path $Exe)
Verifie 'raccourci du menu Démarrer' (Test-Path $Lien)
$v = (Get-ItemProperty $Cle).DisplayVersion
Verifie "version déclarée à Windows ($v) identique à l'exe" ($v -eq (VersionInstallee))
Verifie "l'appli n'est pas lancée par une installation sans fenêtre" (-not (Lance))

EcrireConfig @{ Actives = $true }
Start-Process $Exe
Verifie "l'appli démarre" (Attendre 30 { (AuDemarrage) })
Start-Sleep 5
Verifie "l'appli reste ouverte" (Lance)
$avant = (Get-Item $Exe).CreationTimeUtc
Verifie 'réinstallation appli ouverte : elle est fermée proprement' ((Installer $Installateur) -eq 0)
Verifie "l'ancienne copie est fermée" (Attendre 10 { -not (Lance) })
Verifie 'pas de copie oubliée' (-not (Get-ChildItem $Dossier -Filter 'Cirrova.*.exe'))

$p = Start-Process $Exe -ArgumentList '--preparer-admin' -Wait -PassThru
Verifie 'WinFsp téléchargé, vérifié et installé' ($p.ExitCode -eq 0 -and (Get-ItemProperty 'HKLM:\SOFTWARE\WOW6432Node\WinFsp').InstallDir)

Start-Process (Join-Path $Dossier 'Desinstaller.exe') -ArgumentList '/S' -Wait
Verifie 'désinstallation : dossier retiré' (Attendre 60 { -not (Test-Path $Dossier) })
Verifie 'désinstallation : raccourci et déclaration retirés' (Attendre 10 { -not (Test-Path $Lien) -and -not (Test-Path $Cle) })
Verifie 'désinstallation : plus de lancement avec Windows' (-not (AuDemarrage))
Verifie 'désinstallation : réglages conservés' (Test-Path (Join-Path $env:APPDATA 'Cirrova\config.json'))
