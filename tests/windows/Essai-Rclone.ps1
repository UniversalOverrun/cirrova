<#
  Essai sur un vrai Windows (WinFsp installé) : remplacements par renommage sur un lecteur rclone,
  avec un serveur S3 local. Code de sortie 0 si tout est correct.
  .\essai-windows.ps1 -Rclone .\rclone.exe                       rclone corrigé, réglage de Cirrova : doit réussir
  .\essai-windows.ps1 -Rclone .\rclone.exe -PoigneeCache 5s      rclone corrigé seul : doit réussir aussi
  .\essai-windows.ps1 -Rclone C:\officiel\rclone.exe -PoigneeCache 5s   rclone officiel : doit échouer (bogue d'origine)
#>
param([Parameter(Mandatory)][string]$Rclone, [string]$PoigneeCache = '0s', [string]$Lettre = 'X:', [int]$Port = 5577)
$ErrorActionPreference = 'Stop'
$Rclone = (Resolve-Path $Rclone).Path
$t = Join-Path $env:TEMP ("essai-rclone-" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory "$t\s3\seau", "$t\cache" | Out-Null
$env:RCLONE_CONFIG_CNX_TYPE = 's3'; $env:RCLONE_CONFIG_CNX_PROVIDER = 'Rclone'
$env:RCLONE_CONFIG_CNX_ENDPOINT = "http://127.0.0.1:$Port"
$env:RCLONE_CONFIG_CNX_ACCESS_KEY_ID = 'essai'; $env:RCLONE_CONFIG_CNX_SECRET_ACCESS_KEY = 'essai'
$env:RCLONE_VFS_HANDLE_CACHING = $PoigneeCache
Add-Type @'
using System.Runtime.InteropServices;
public static class Fichiers {
  [DllImport("kernel32", CharSet = CharSet.Unicode, SetLastError = true)]
  public static extern bool MoveFileEx(string de, string vers, uint options);
}
'@
$echecs = 0
$s3 = Start-Process $Rclone "serve s3 --addr 127.0.0.1:$Port `"$t\s3`"" -PassThru -WindowStyle Hidden -RedirectStandardError "$t\s3.log"
$m = $null
try {
  Start-Sleep 2
  $m = Start-Process $Rclone ("mount cnx:seau $Lettre --network-mode --vfs-cache-mode full --vfs-write-back 5s --dir-cache-time 8760h " +
    "--vfs-fast-fingerprint --use-server-modtime --attr-timeout 5s --cache-dir `"$t\cache`" --log-level INFO --log-file `"$t\mount.log`"") -PassThru -WindowStyle Hidden
  for ($i = 0; $i -lt 60 -and -not (Test-Path "$Lettre\"); $i++) { Start-Sleep -Milliseconds 500 }
  if (-not (Test-Path "$Lettre\")) { throw 'le lecteur ne se monte pas' }

  $cas = 'lu', 'ouvert', 'nonlu'
  foreach ($c in $cas) { [IO.File]::WriteAllText("$Lettre\$c.md", 'A' * 4192) }
  Start-Sleep 12
  $poignee = $null
  foreach ($c in $cas) {
    $f = "$Lettre\$c.md"
    if ($c -eq 'lu') { [void][IO.File]::ReadAllText($f) }
    if ($c -eq 'ouvert') { $poignee = [IO.File]::Open($f, 'Open', 'Read', 'ReadWrite, Delete'); [void]$poignee.ReadByte() }
    [IO.File]::WriteAllText("$f.tmp", 'B' * 5000)
    $ok = [Fichiers]::MoveFileEx("$f.tmp", $f, 1)
    $e = [Runtime.InteropServices.Marshal]::GetLastWin32Error()
    Write-Host "$c : renommage accepte=$ok erreur=$e"
    # Un refus annoncé est acceptable si un programme tient le fichier : l'original doit alors rester intact.
    Set-Variable "attendu_$c" $(if ($ok) { 'B' * 5000 } else { 'A' * 4192 })
    if (-not $ok -and $c -ne 'ouvert') { $echecs++; Write-Host "  ECHEC : refus inattendu" }
  }
  Start-Sleep 2
  if ($poignee) { $poignee.Dispose() }
  Start-Sleep 15
  foreach ($c in $cas) {
    $attendu = Get-Variable "attendu_$c" -ValueOnly
    foreach ($p in "$Lettre\$c.md", "$t\s3\seau\$c.md") {
      $lu = [IO.File]::ReadAllText($p)
      if ($lu -ceq $attendu) { Write-Host "OK    $p ($($lu.Length) octets)" }
      else { $echecs++; Write-Host "ECHEC $p : $($lu.Length) octets, attendu $($attendu.Length)" }
    }
  }
} catch { $echecs++; Write-Host "ECHEC : $_" }
finally {
  if ($m -and -not $m.HasExited) { Stop-Process -Id $m.Id -Force }
  if (-not $s3.HasExited) { Stop-Process -Id $s3.Id -Force }
}
Get-Content "$t\mount.log" -ErrorAction SilentlyContinue | Select-String 'ERROR|failed' | Select-Object -First 20
Write-Host "Echecs : $echecs (journaux : $t)"
exit [int]($echecs -gt 0)
