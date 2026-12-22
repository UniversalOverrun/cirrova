param([string]$Essai)
. "$PSScriptRoot\Commun.ps1"
$journal = Join-Path $env:RUNNER_TEMP 'serveur.log'
$serveur = Start-Process python -ArgumentList '-u', '-m', 'http.server', '8099', '--bind', '127.0.0.1', '--directory', "`"$Essai\site`"" -RedirectStandardError $journal -PassThru -WindowStyle Hidden
function Demandes { [string](Get-Content $journal -Raw -ErrorAction SilentlyContinue) }
$s3 = $null
try {
    # Un vrai lecteur, sur un serveur S3 local : il doit être coupé puis revenir après la mise à jour.
    InstallerWinFsp
    $rclone = Join-Path $env:RUNNER_TEMP 'rclone-serveur.exe'
    RcloneCorrige $rclone
    $cloud = Join-Path $env:RUNNER_TEMP 'cloud'
    New-Item -ItemType Directory "$cloud\seau" | Out-Null
    Set-Content "$cloud\seau\temoin.txt" 'bonjour' -NoNewline
    $s3 = Start-Process $rclone "serve s3 --addr 127.0.0.1:5588 --auth-key essai,essaiessai `"$cloud`"" -PassThru -WindowStyle Hidden
    cmdkey /generic:Cirrova:S3:essai001 /user:essai /pass:essaiessai | Out-Null
    $lecteur = @{ Id = 'essai001'; Fournisseur = 'AutreS3'; Region = 'us-east-1'; EndpointPerso = 'http://127.0.0.1:5588'; Bucket = 'seau'; Lettre = 'X'; NomAffiche = 'Essai'; MonterAuDemarrage = $true }
    function TemoinLisible { try { [IO.File]::ReadAllText('X:\temoin.txt') -eq 'bonjour' } catch { $false } }

    # Dossier choisi et raccourcis décochés : la mise à jour automatique doit les respecter.
    $Dossier = 'C:\Mes applis\Cirrova'
    $Exe = "$Dossier\Cirrova.exe"
    Verifie 'installation de la 0.4.90' ((Installer "$Essai\ancienne\Cirrova-Installateur-0.4.90.exe" "/MENU=0 /BUREAU=0 /D=$Dossier") -eq 0 -and (VersionInstallee) -eq '0.4.90')

    # Fenêtre de réglage, avec une plage qui passe minuit.
    EcrireConfig @{ Actives = $true; PlagesSeulement = $true; Jours = 1, 2, 3, 4, 5; Plages = @(@{ Debut = '12:00'; Fin = '13:30' }, @{ Debut = '22:00'; Fin = '06:00' }) }
    $f = Start-Process $Exe -ArgumentList '--fenetre-maj' -PassThru
    Start-Sleep 8; Capture 'reglages'
    Verifie 'la fenêtre de réglage reste ouverte' (-not $f.HasExited)
    Stop-Process $f

    # Hors plage : aucune demande au serveur, même après la première recherche (2 minutes).
    $h = (Get-Date).AddHours(3)
    EcrireConfig @{ Actives = $true; PlagesSeulement = $true; Jours = 0, 1, 2, 3, 4, 5, 6; Plages = @(@{ Debut = $h.ToString('HH:mm'); Fin = $h.AddHours(1).ToString('HH:mm') }) }
    Start-Process $Exe
    Start-Sleep 145
    Verifie 'hors plage : aucune recherche' ((Lance) -and (Demandes) -notmatch 'version.json')
    Verifie 'fermeture demandée par l''installateur' ((Installer "$Essai\ancienne\Cirrova-Installateur-0.4.90.exe") -eq 0)

    # À tout moment : recherche, téléchargement, compte à rebours, remplacement, relance.
    EcrireConfig @{ Actives = $true } $lecteur
    Start-Process $Exe
    Verifie 'lecteur X: monté par la 0.4.90' (Attendre 45 { TemoinLisible })
    $avant = (Get-Process rclone).Id
    Verifie 'annonce lue' (Attendre 160 { (Demandes) -match 'latest/download/version.json' })
    Verifie 'installateur téléchargé' (Attendre 60 { (Demandes) -match 'Cirrova-Installateur-0.4.91.exe' })
    Start-Sleep 12; Capture 'compte-a-rebours'
    Verifie 'pas encore remplacé pendant le compte à rebours' ((VersionInstallee) -eq '0.4.90')
    Verifie 'nouvelle version installée' (Attendre 120 { (Test-Path $Exe) -and (VersionInstallee) -eq '0.4.91' })
    Verifie 'appli relancée dans la nouvelle version' (Attendre 40 { ((Get-Content (Join-Path $env:APPDATA 'Cirrova\config.json') -Raw | ConvertFrom-Json).DerniereVersion -eq '0.4.91') -and (Lance) })
    Verifie 'dossier choisi conservé' ((Get-Process Cirrova).Path -eq $Exe -and -not (Test-Path (Join-Path $env:LOCALAPPDATA 'Programs\Cirrova')))
    Verifie 'aucun raccourci recréé' (-not (Test-Path $Lien) -and -not (Test-Path $Bureau))
    Verifie 'lecteur X: revenu après la mise à jour' (Attendre 45 { TemoinLisible })
    Verifie 'ancien lecteur bien fermé' (-not (Get-Process rclone | Where-Object Id -in $avant))
    Start-Sleep 4; Capture 'apres'
    Verifie 'installateur téléchargé effacé' (-not (Get-ChildItem (Join-Path $env:LOCALAPPDATA 'Cirrova\mise-a-jour') -File -ErrorAction SilentlyContinue))
}
finally {
    try { Capture 'fin' } catch { }
    Get-Content $journal -ErrorAction SilentlyContinue | Select-Object -Last 10
    Get-Process Cirrova, Cirrova-Installateur* -ErrorAction SilentlyContinue | Stop-Process -Force
    Get-Process rclone, rclone-serveur -ErrorAction SilentlyContinue | Stop-Process -Force
    Stop-Process $serveur
    if (Test-Path "$env:APPDATA\Cirrova\erreurs.log") { Get-Content "$env:APPDATA\Cirrova\erreurs.log" }
}
