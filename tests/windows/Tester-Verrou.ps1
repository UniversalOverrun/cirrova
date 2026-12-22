# Verrou entre PC sur un vrai lecteur : un fichier de la liste CIRROVA_VERROUS s'ouvre, mais ne peut être ni modifié,
# ni remplacé, ni renommé, ni supprimé. À lancer après Tester-Rclone.ps1, qui installe WinFsp.
. "$PSScriptRoot\Commun.ps1"
$rclone = Join-Path $env:RUNNER_TEMP 'rclone.exe'
RcloneCorrige $rclone
$t = Join-Path $env:RUNNER_TEMP ('verrou-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory "$t\s3\seau", "$t\cache" | Out-Null
$env:RCLONE_CONFIG_CNX_TYPE = 's3'; $env:RCLONE_CONFIG_CNX_PROVIDER = 'Rclone'
$env:RCLONE_CONFIG_CNX_ENDPOINT = 'http://127.0.0.1:5599'
$env:RCLONE_CONFIG_CNX_ACCESS_KEY_ID = 'essai'; $env:RCLONE_CONFIG_CNX_SECRET_ACCESS_KEY = 'essai'
$env:RCLONE_VFS_HANDLE_CACHING = '0s'
$env:CIRROVA_VERROUS = "$t\verrous.txt"
Add-Type @'
using System.Runtime.InteropServices;
public static class Remplacer {
  [DllImport("kernel32", CharSet = CharSet.Unicode, SetLastError = true)]
  public static extern bool MoveFileEx(string de, string vers, uint options);
}
'@
function Refuse($nom, [scriptblock]$action) {
    $erreur = $null
    try { & $action } catch { $erreur = $_.Exception.Message }
    if ($null -eq $erreur) { throw "ÉCHEC : $nom aurait dû être refusé" }
    Write-Host "ok      $nom refusé ($erreur)"
}
function Verrouiller($secondes, [string[]]$fichiers) {
    $fin = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds() + $secondes
    [IO.File]::WriteAllText($env:CIRROVA_VERROUS, (($fichiers | ForEach-Object { "$fin`t$_`n" }) -join ''))
}
function EstLibre($f) { try { [IO.File]::AppendAllText($f, '+'); $true } catch { $false } }

$l = 'U:'; $f = "$l\Dossier\été.txt"
$s3 = Start-Process $rclone "serve s3 --addr 127.0.0.1:5599 `"$t\s3`"" -PassThru -WindowStyle Hidden -RedirectStandardError "$t\s3.log"
$m = $null
try {
    Start-Sleep 2
    $m = Start-Process $rclone ("mount cnx:seau $l --network-mode --vfs-cache-mode full --vfs-write-back 1s --dir-cache-time 8760h --use-server-modtime " +
        "--vfs-fast-fingerprint --attr-timeout 5s --cache-dir `"$t\cache`" --log-file `"$t\mount.log`" --log-level INFO") -PassThru -WindowStyle Hidden
    Verifie 'lecteur monté' (Attendre 30 { Test-Path "$l\" })
    Verifie 'dossier du cache au nom fixe' ((Get-ChildItem "$t\cache\vfsMeta" -Name) -eq 'cnx')
    New-Item -ItemType Directory "$l\Dossier" | Out-Null
    [IO.File]::WriteAllText($f, 'original'); [IO.File]::WriteAllText("$l\Dossier\libre.txt", 'libre'); [IO.File]::WriteAllText("$l\Dossier\neuf.tmp", 'neuf')
    Start-Sleep 4

    Verrouiller 600 'dossier/ÉTÉ.txt'   # autre casse : Windows n'en tient pas compte
    Start-Sleep 8
    Verifie 'lecture possible' ([IO.File]::ReadAllText($f) -eq 'original')
    Verifie 'marqué lecture seule' ([bool]([IO.File]::GetAttributes($f) -band [IO.FileAttributes]::ReadOnly))
    Refuse 'écriture' { [IO.File]::WriteAllText($f, 'écrasé') }
    Refuse 'ajout' { [IO.File]::AppendAllText($f, 'écrasé') }
    Refuse 'suppression' { [IO.File]::Delete($f) }
    Refuse 'renommage' { [IO.File]::Move($f, "$l\Dossier\autre.txt") }
    Refuse 'renommage du dossier' { [IO.Directory]::Move("$l\Dossier", "$l\Dossier2") }
    Verifie 'remplacement par renommage refusé' (-not [Remplacer]::MoveFileEx("$l\Dossier\neuf.tmp", $f, 1))
    Verifie 'autre fichier du dossier modifiable' (EstLibre "$l\Dossier\libre.txt")
    Start-Sleep 6
    Verifie 'original intact, lecteur' ([IO.File]::ReadAllText($f) -eq 'original')
    Verifie 'original intact, cloud' ([IO.File]::ReadAllText("$t\s3\seau\Dossier\été.txt") -eq 'original')

    Verrouiller 600 @()
    Verifie 'libéré quand la liste se vide' (Attendre 15 { EstLibre $f })
    Verrouiller 12 'Dossier/été.txt'
    Start-Sleep 7
    Verifie 'verrouillé à nouveau' (-not (EstLibre $f))
    Verifie 'libéré à expiration, sans Cirrova' (Attendre 25 { EstLibre $f })
    [IO.File]::Delete($f)
    Verifie 'suppression possible ensuite' (-not (Test-Path $f))
} catch { Get-Content "$t\mount.log" -ErrorAction SilentlyContinue | Select-Object -Last 30 | Out-Host; throw }
finally {
    if ($m -and -not $m.HasExited) { Stop-Process -Id $m.Id -Force }
    if (-not $s3.HasExited) { Stop-Process -Id $s3.Id -Force }
}
exit 0
