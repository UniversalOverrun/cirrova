<#
.SYNOPSIS
  Crée la clé qui signe les mises à jour de Cirrova (une seule fois, sur le PC principal).
.DESCRIPTION
  - la clé PRIVÉE est copiée dans le presse-papiers, pour la coller dans les secrets du dépôt GitHub
    (nom : CLE_MISE_A_JOUR), et enregistrée dans un fichier à garder en lieu sûr ;
  - la clé PUBLIQUE est affichée et enregistrée : elle est embarquée dans l'appli, elle n'a rien de secret.
#>
[CmdletBinding()]
param([string]$Dossier = '', [switch]$Essai)
$ErrorActionPreference = 'Stop'
if (-not $Dossier) { $Dossier = Join-Path ([Environment]::GetFolderPath('MyDocuments')) 'Cle Cirrova' }
$prive = Join-Path $Dossier 'cle-privee-A-GARDER-SECRETE.txt'
$public = Join-Path $Dossier 'cle-publique.pem'
try {
    if (Test-Path $prive) { throw "Une clé existe déjà dans $Dossier. La remplacer empêcherait les PC installés de se mettre à jour." }
    New-Item -ItemType Directory -Force -Path $Dossier | Out-Null

    $p = New-Object System.Security.Cryptography.CngKeyCreationParameters
    $p.ExportPolicy = [System.Security.Cryptography.CngExportPolicies]::AllowPlaintextExport
    $cle = [System.Security.Cryptography.CngKey]::Create([System.Security.Cryptography.CngAlgorithm]::ECDsaP256, $null, $p)
    $secret = [Convert]::ToBase64String($cle.Export([System.Security.Cryptography.CngKeyBlobFormat]::Pkcs8PrivateBlob))
    # Blob Windows : 8 octets d'en-tête puis le point (X, Y). On le remet au format PEM standard.
    $blob = $cle.Export([System.Security.Cryptography.CngKeyBlobFormat]::EccPublicBlob)
    [byte[]]$entete = 0x30,0x59,0x30,0x13,0x06,0x07,0x2A,0x86,0x48,0xCE,0x3D,0x02,0x01,0x06,0x08,0x2A,0x86,0x48,0xCE,0x3D,0x03,0x01,0x07,0x03,0x42,0x00,0x04
    $b64 = [Convert]::ToBase64String([byte[]]($entete + $blob[8..71]))
    $pem = "-----BEGIN PUBLIC KEY-----`n" + $b64.Substring(0, 64) + "`n" + $b64.Substring(64) + "`n-----END PUBLIC KEY-----`n"
    [IO.File]::WriteAllText($prive, $secret)
    [IO.File]::WriteAllText($public, $pem)

    if (-not $Essai) {
        Set-Clipboard -Value $secret
        Write-Host 'La clé privée est dans le presse-papiers.' -ForegroundColor Green
        Write-Host ''
        Write-Host '1. La page GitHub va s''ouvrir. Dans « Name », tape :  CLE_MISE_A_JOUR'
        Write-Host '2. Dans « Secret », colle (Ctrl+V), puis clique « Add secret ».'
        Write-Host "3. Garde une copie de ce fichier en lieu sûr (gestionnaire de mots de passe) :"
        Write-Host "   $prive"
        Write-Host '   Ne l''envoie à personne, même pas à Claude. Sans lui, impossible de publier si le secret GitHub est perdu.'
        Write-Host ''
        Write-Host '4. Envoie à Claude cette clé PUBLIQUE (elle n''est pas secrète) :' -ForegroundColor Green
        Write-Host ''
        Write-Host $pem
        Start-Process 'https://github.com/UniversalOverrun/cirrova-windows/settings/secrets/actions/new'
    }
} catch {
    Write-Host "Erreur : $($_.Exception.Message)" -ForegroundColor Red
    if ($Essai) { exit 1 }
}
if (-not $Essai) { Read-Host 'Appuie sur Entrée pour fermer' }
