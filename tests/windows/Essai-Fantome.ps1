<#
  Essai sur un vrai Windows (WinFsp installé) : un fichier supprimé pendant qu'il est ouvert ne doit pas bloquer son nom
  (« existe déjà » alors qu'il n'est pas dans le dossier), et une trace laissée par une ancienne version doit être mise
  de côté au démarrage, jamais effacée. Serveur S3 local. Code de sortie 0 si tout est correct.
#>
param([Parameter(Mandatory)][string]$Rclone, [string]$Lettre = 'X:', [int]$Port = 5578)
$ErrorActionPreference = 'Stop'
$Rclone = (Resolve-Path $Rclone).Path
$t = Join-Path $env:TEMP ("essai-fantome-" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory "$t\s3\seau", "$t\cache" | Out-Null
$env:RCLONE_CONFIG_CNX_TYPE = 's3'; $env:RCLONE_CONFIG_CNX_PROVIDER = 'Rclone'
$env:RCLONE_CONFIG_CNX_ENDPOINT = "http://127.0.0.1:$Port"
$env:RCLONE_CONFIG_CNX_ACCESS_KEY_ID = 'essai'; $env:RCLONE_CONFIG_CNX_SECRET_ACCESS_KEY = 'essai'
$env:RCLONE_VFS_HANDLE_CACHING = '0s'
$script:echecs = 0
$script:m = $null
function Verifie($nom, $ok) { if ($ok) { Write-Host "OK    $nom" } else { $script:echecs++; Write-Host "ECHEC $nom" } }
function Monter {
  # « cnx: » sans bucket : mode « tous les buckets » de Cirrova
  $script:m = Start-Process $Rclone ("mount cnx: $Lettre --network-mode --vfs-cache-mode full --vfs-write-back 5s --dir-cache-time 8760h " +
    "--vfs-fast-fingerprint --use-server-modtime --attr-timeout 5s --cache-dir `"$t\cache`" --log-level DEBUG --log-file `"$t\mount.log`"") -PassThru -WindowStyle Hidden
  for ($i = 0; $i -lt 60 -and -not (Test-Path "$Lettre\seau"); $i++) { Start-Sleep -Milliseconds 500 }
  if (-not (Test-Path "$Lettre\seau")) { throw 'le lecteur ne se monte pas' }
}
function Demonter {
  Stop-Process -Id $script:m.Id -Force; $script:m.WaitForExit()
  for ($i = 0; $i -lt 40 -and (Test-Path "$Lettre\"); $i++) { Start-Sleep -Milliseconds 250 }
}
function Creer($nom) {
  try { $f = [IO.File]::Open("$Lettre\seau\$nom", 'CreateNew', 'ReadWrite', 'ReadWrite, Delete'); $f.WriteByte(66); $f.Dispose(); return $true }
  catch { Write-Host "      $($_.Exception.InnerException.Message)"; return $false }
}
# rclone ajoute parfois une empreinte au nom du dossier : cnx{xxxxx}
function Cache($d) { (Get-ChildItem "$t\cache\$d" -Directory -Filter 'cnx*' | Select-Object -First 1).FullName + '\seau' }
function Trace($nom) { foreach ($d in 'vfs', 'vfsMeta') { $p = "$(Cache $d)\$nom"; if (Test-Path $p) { Write-Host "      reste $d : $((Get-Item $p).Length) octets $(if ($d -eq 'vfsMeta') { (Get-Content $p -Raw) -replace '\s+', ' ' })" } } }

$s3 = Start-Process $Rclone "serve s3 --addr 127.0.0.1:$Port `"$t\s3`"" -PassThru -WindowStyle Hidden -RedirectStandardError "$t\s3.log"
try {
  Start-Sleep 2
  Monter
  # « libre » : suppression simple. « tenu » : un programme (antivirus…) tient le fichier du cache pendant la suppression.
  foreach ($cas in 'libre', 'tenu') {
    $nom = "$cas.lock"
    $f = New-Object IO.FileStream "$Lettre\seau\$nom", 'CreateNew', 'ReadWrite', 'ReadWrite, Delete', 4096, ([IO.FileOptions]::DeleteOnClose)
    $f.Write([byte[]](,65 * 77), 0, 77); $f.Flush($true)
    $prise = if ($cas -eq 'tenu') { [IO.File]::Open("$(Cache vfs)\$nom", 'Open', 'Read', 'ReadWrite') }
    $f.Dispose()
    Start-Sleep 2
    if ($prise) { $prise.Dispose() }
    Trace $nom
    Verifie "$cas : absent du dossier" (-not (Test-Path "$Lettre\seau\$nom"))
    Verifie "$cas : on peut le recréer" (Creer $nom)
  }
  Demonter

  # Trace laissée par une ancienne version, et vrai fichier en attente d'envoi
  foreach ($x in @(@('fantome.lock', 'false'), @('attente.txt', 'true'))) {
    New-Item -ItemType Directory -Force (Cache vfs), (Cache vfsMeta) | Out-Null
    [IO.File]::WriteAllText("$(Cache vfs)\$($x[0])", 'C' * 77)
    $d = (Get-Date).ToString('o')
    [IO.File]::WriteAllText("$(Cache vfsMeta)\$($x[0])", "{`"ModTime`":`"$d`",`"ATime`":`"$d`",`"Size`":77,`"Rs`":null,`"Fingerprint`":`"`",`"Dirty`":$($x[1])}")
  }
  Monter
  Start-Sleep 10
  $cote = @(Get-ChildItem "$t\cache\vfsSetAside" -Recurse -File -ErrorAction SilentlyContinue)
  Verifie 'démarrage : ancienne trace mise de côté, contenu intact' ($cote.Count -eq 1 -and [IO.File]::ReadAllText($cote[0].FullName) -ceq ('C' * 77))
  Verifie 'démarrage : ancienne trace pas renvoyée au cloud' (-not (Test-Path "$t\s3\seau\fantome.lock"))
  Verifie 'démarrage : on peut recréer le fichier' (Creer 'fantome.lock')
  Verifie 'démarrage : le fichier en attente est envoyé' ((Test-Path "$t\s3\seau\attente.txt") -and [IO.File]::ReadAllText("$t\s3\seau\attente.txt") -ceq ('C' * 77))
} catch { $script:echecs++; Write-Host "ECHEC : $_" }
finally {
  if ($script:m -and -not $script:m.HasExited) { Stop-Process -Id $script:m.Id -Force }
  if (-not $s3.HasExited) { Stop-Process -Id $s3.Id -Force }
}
if ($script:echecs) {
  Get-ChildItem "$t\cache" -Recurse -File -ErrorAction SilentlyContinue | ForEach-Object { Write-Host "      $($_.FullName.Substring($t.Length)) $($_.Length)" }
  Get-Content "$t\mount.log" -ErrorAction SilentlyContinue | Select-String "lock|ERROR" | Select-Object -First 150
}
Write-Host "Echecs : $script:echecs (journaux : $t)"
exit [int]($script:echecs -gt 0)
