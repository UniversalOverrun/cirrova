# L'appli complète sur un vrai lecteur : passage des versions publiées 0.4.1 et 0.4.2 à celle-ci avec des fichiers pas
# encore envoyés, puis verrou entre PC. Les anciennes versions doivent oublier le fichier (preuve que l'essai voit le défaut).
param([Parameter(Mandatory)][string]$Installateur)
. "$PSScriptRoot\Commun.ps1"
$cache = Join-Path $env:APPDATA 'Cirrova\cache\essai001'
$cloud = Join-Path $env:RUNNER_TEMP 'cloud'
$serveur = Join-Path $env:RUNNER_TEMP 'rclone-serveur.exe'
$env:RCLONE_CONFIG_CNX_TYPE = 's3'; $env:RCLONE_CONFIG_CNX_PROVIDER = 'Other'; $env:RCLONE_CONFIG_CNX_ENDPOINT = 'http://127.0.0.1:5588'
$env:RCLONE_CONFIG_CNX_ACCESS_KEY_ID = 'essai'; $env:RCLONE_CONFIG_CNX_SECRET_ACCESS_KEY = 'essaiessai'
function Cloud { $script:s3 = Start-Process $serveur "serve s3 --addr 127.0.0.1:5588 --auth-key essai,essaiessai `"$cloud`"" -PassThru -WindowStyle Hidden; Start-Sleep 2 }
function Lisible { try { [IO.File]::ReadAllText('X:\temoin.txt') -eq 'bonjour' } catch { $false } }
function Dossiers { [string](Get-ChildItem "$cache\vfsMeta" -Name -ErrorAction SilentlyContinue) }
function Couper { Get-Process Cirrova, rclone -ErrorAction SilentlyContinue | Stop-Process -Force; Start-Sleep 3 }
function Demarrer($quoi) {
    Start-Process $Exe
    Verifie "$quoi : lecteur monté" (Attendre 60 { Lisible })
}
function Contient($fichier, $texte) { try { [IO.File]::ReadAllText($fichier) -ceq $texte } catch { $false } }
function Modifiable { try { [IO.File]::AppendAllText('X:\temoin.txt', ''); $f = [IO.File]::Open('X:\temoin.txt', 'Open', 'Write'); $f.Dispose(); $true } catch { $false } }

$s3 = $null
try {
    InstallerWinFsp
    RcloneCorrige $serveur
    New-Item -ItemType Directory "$cloud\seau" | Out-Null
    [IO.File]::WriteAllText("$cloud\seau\temoin.txt", 'bonjour')
    cmdkey /generic:Cirrova:S3:essai001 /user:essai /pass:essaiessai | Out-Null
    EcrireConfig @{ Actives = $false } @{ Id = 'essai001'; Fournisseur = 'AutreS3'; Region = 'us-east-1'; EndpointPerso = 'http://127.0.0.1:5588'
        Bucket = 'seau'; Lettre = 'X'; NomAffiche = 'Essai'; MonterAuDemarrage = $true }

    foreach ($v in '0.4.1', '0.4.2') {
        $ancien = Join-Path $env:RUNNER_TEMP "ancien-$v.exe"
        Invoke-WebRequest "https://github.com/UniversalOverrun/cirrova-windows/releases/download/v$v/Cirrova-Installateur-$v.exe" -OutFile $ancien
        Verifie "installation de la $v" ((Installer $ancien) -eq 0 -and (VersionInstallee) -eq $v)
        Couper
        Cloud
        Demarrer $v
        if ($v -eq '0.4.2') {
            Start-Sleep 15
            Verifie 'défaut visible : la 0.4.2 oublie le fichier de la 0.4.1' (-not (Test-Path "$cloud\seau\oublie-0.4.1.txt"))
        }
        Stop-Process $s3 -Force
        [IO.File]::WriteAllText("X:\oublie-$v.txt", "écrit par la $v")
        Start-Sleep 8
        Couper
        Verifie "fichier de la $v pas envoyé" (-not (Test-Path "$cloud\seau\oublie-$v.txt"))
    }
    Write-Host "Dossiers du cache avant : $(Dossiers)"
    Verifie 'deux anciens dossiers dans le cache' ((Dossiers).Split(' ').Count -eq 2)

    Verifie 'installation de cette version' ((Installer $Installateur) -eq 0)
    Couper
    Cloud
    Demarrer 'cette version'
    foreach ($v in '0.4.1', '0.4.2') { Verifie "fichier oublié de la $v envoyé" (Attendre 60 { Contient "$cloud\seau\oublie-$v.txt" "écrit par la $v" }) }
    Verifie 'un seul dossier de cache, au nom fixe' (Attendre 30 { (Dossiers) -eq 'cnx' })

    # Coupure en plein travail avec cette version : l'envoi reprend.
    Stop-Process $s3 -Force
    [IO.File]::WriteAllText('X:\reprise.txt', 'reprise')
    Start-Sleep 8
    Couper
    Cloud
    Demarrer 'après coupure'
    Verifie 'envoi repris' (Attendre 60 { Contient "$cloud\seau\reprise.txt" 'reprise' })

    # Dossiers : notés dans le journal que lit l'historique.
    [void][IO.Directory]::CreateDirectory('X:\dossier-a'); [IO.Directory]::Move('X:\dossier-a', 'X:\dossier-b'); [IO.Directory]::Delete('X:\dossier-b')
    Start-Sleep 2
    $lignes = Get-ChildItem "$env:APPDATA\Cirrova\journal\essai001" -Filter *.log | Sort-Object LastWriteTime | Select-Object -Last 1 | Get-Content
    foreach ($m in 'Directory created.*dossier-a', 'Directory renamed.*dossier-a', 'Directory deleted.*dossier-b') { Verifie "journal : $m" ([bool]($lignes -match $m)) }

    # Document ouvert dans Word sur ce PC : signalé aux autres, puis libéré à la fermeture.
    [IO.File]::WriteAllText('X:\rapport.docx', 'rapport')
    [IO.File]::WriteAllText('X:\~$rapport.docx', 'moi')
    $fiche = "$cloud\seau\.cirrova\verrous\$($env:COMPUTERNAME -replace '[^\w-]', '_').json"
    Verifie 'document ouvert signalé aux autres PC' (Attendre 45 { (Test-Path $fiche) -and (Get-Content $fiche -Raw) -match 'seau/rapport\.docx' })

    # Fichier utilisé sur un autre PC : lecture seule ici.
    Verifie 'modifiable au départ' (Modifiable)
    $m = [DateTime]::UtcNow
    ConvertTo-Json -Depth 4 @{ PC = 'AUTRE-PC'; Utilisateur = 'autre'; Cle = '?'; MisAJour = $m.ToString('o'); Expire = $m.AddMinutes(10).ToString('o')
        Fichiers = @(@{ Fichier = 'seau/temoin.txt'; Depuis = $m.AddHours(-1).ToString('o') }) } | Set-Content "$env:RUNNER_TEMP\autre.json" -Encoding utf8
    & $serveur copyto "$env:RUNNER_TEMP\autre.json" cnx:seau/.cirrova/verrous/AUTRE-PC.json 2>$null
    Verifie 'lecture seule quand un autre PC l''utilise' (Attendre 60 { -not (Modifiable) })
    Verifie 'toujours lisible' (Lisible)
    & $serveur deletefile cnx:seau/.cirrova/verrous/AUTRE-PC.json 2>$null
    Verifie 'libéré ensuite' (Attendre 60 { Modifiable })
}
finally {
    Write-Host "Dossiers du cache : $(Dossiers)"
    try { Capture 'passage' } catch { }
    Get-ChildItem "$env:APPDATA\Cirrova\journal" -Recurse -Filter *.log -ErrorAction SilentlyContinue | Sort-Object LastWriteTime | Select-Object -Last 1 | Get-Content -Tail 15
    if (Test-Path "$env:APPDATA\Cirrova\erreurs.log") { Get-Content "$env:APPDATA\Cirrova\erreurs.log" }
    Get-Process Cirrova, rclone, rclone-serveur -ErrorAction SilentlyContinue | Stop-Process -Force
}
exit 0
