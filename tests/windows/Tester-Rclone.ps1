# Correction des fichiers vidés à 0 octet, sur un vrai Windows avec WinFsp. Le rclone officiel doit échouer
# au même essai : c'est la preuve que l'essai voit bien le bogue d'origine.
. "$PSScriptRoot\Commun.ps1"
InstallerWinFsp
$corrige = Join-Path $env:RUNNER_TEMP 'rclone.exe'
RcloneCorrige $corrige
$zip = Join-Path $env:RUNNER_TEMP 'officiel.zip'
Invoke-WebRequest 'https://github.com/rclone/rclone/releases/download/v1.76.1/rclone-v1.76.1-windows-amd64.zip' -OutFile $zip
if ((Get-FileHash $zip).Hash -ne 'dd427474e0cdb8bf1461c742340c893f153ec7bede92e5c1c80659248ec1dfa8') { throw 'rclone officiel : empreinte inattendue' }
Expand-Archive $zip (Join-Path $env:RUNNER_TEMP 'officiel')
$officiel = (Get-ChildItem (Join-Path $env:RUNNER_TEMP 'officiel') -Recurse -Filter rclone.exe).FullName

$resultats = @(foreach ($e in @(
        @{ Nom = 'rclone corrigé, réglage de Cirrova (0s)'; Exe = $corrige; Poignee = '0s'; Attendu = 0 },
        @{ Nom = 'rclone corrigé seul (5s)'; Exe = $corrige; Poignee = '5s'; Attendu = 0 },
        @{ Nom = 'rclone officiel 1.76.1 (5s) : bogue visible'; Exe = $officiel; Poignee = '5s'; Attendu = 1 })) {
    Write-Host "===== $($e.Nom)"
    & pwsh -NoProfile -File "$PSScriptRoot\Essai-Rclone.ps1" -Rclone $e.Exe -PoigneeCache $e.Poignee | Out-Host
    [pscustomobject]@{ Nom = $e.Nom; Ok = $LASTEXITCODE -eq $e.Attendu }
})
# Fichier supprimé pendant qu'il est ouvert : son nom ne doit pas rester bloqué
$resultats += foreach ($e in @(
        @{ Nom = 'fichier fantôme : rclone corrigé'; Exe = $corrige; Attendu = 0 },
        @{ Nom = 'fichier fantôme : rclone officiel 1.76.1, bogue visible'; Exe = $officiel; Attendu = 1 })) {
    Write-Host "===== $($e.Nom)"
    & pwsh -NoProfile -File "$PSScriptRoot\Essai-Fantome.ps1" -Rclone $e.Exe | Out-Host
    [pscustomobject]@{ Nom = $e.Nom; Ok = $LASTEXITCODE -eq $e.Attendu }
}
$resultats | ForEach-Object { Write-Host "$(if ($_.Ok) { 'ok      ' } else { 'ÉCHEC   ' })$($_.Nom)" }
if ($resultats.Ok -contains $false) { exit 1 }
exit 0   # sinon le code du dernier essai (échec attendu du rclone officiel) serait renvoyé
