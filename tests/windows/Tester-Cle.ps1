# La clé créée sous Windows doit être lisible par openssl et former une vraie paire.
$ErrorActionPreference = 'Stop'
$d = Join-Path $env:RUNNER_TEMP 'cle'
& "$PSScriptRoot\..\..\outils\Creer-Cle.ps1" -Dossier $d -Essai
$b64 = [IO.File]::ReadAllText("$d\cle-privee-A-GARDER-SECRETE.txt")
$pem = "-----BEGIN PRIVATE KEY-----`n" + ($b64 -replace '(.{64})', "`$1`n").TrimEnd() + "`n-----END PRIVATE KEY-----`n"
[IO.File]::WriteAllText("$d\privee.pem", $pem)
$openssl = 'C:\Program Files\Git\usr\bin\openssl.exe'
Set-Content "$d\installateur.exe" 'essai'
$env:PATH = "C:\Program Files\Git\usr\bin;$env:PATH"
python "$PSScriptRoot\..\..\outils\annonce.py" 1.2.3 "$d\installateur.exe" "$d\privee.pem" "$d\cle-publique.pem" "$d\version.json"
if ($LASTEXITCODE -ne 0 -or -not (Test-Path "$d\version.json")) { throw 'La paire de clés ne fonctionne pas.' }
Write-Host 'ok      clé créée, signature vérifiée'
