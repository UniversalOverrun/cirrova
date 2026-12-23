# Services autres que S3 sur un vrai Windows : la vraie fenêtre d'ajout (voir source/EssaiLecteur.cs), puis un vrai lecteur.
. "$PSScriptRoot\Commun.ps1"
InstallerWinFsp
$t = Join-Path $env:RUNNER_TEMP ('services-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory "$t\disque\Mes docs" | Out-Null
$rclone = "$t\rclone.exe"
RcloneCorrige $rclone
dotnet build "$PSScriptRoot\..\..\source\Cirrova.csproj" -c Release -o "$t\appli" -p:TestMaj=true -v q -nologo
if ($LASTEXITCODE -ne 0) { throw 'Compilation impossible' }
$serveurs = @(); $services = @(); $port = 5801
try {
    foreach ($s in 'sftp', 'ftp', 'webdav') {
        $serveurs += Start-Process $rclone "serve $s `"$t\disque`" --addr 127.0.0.1:$port --user essai --pass Motdepasse1" -PassThru -WindowStyle Hidden -RedirectStandardError "$t\$s.log"
        $nom = @{ sftp = 'Sftp'; ftp = 'Ftp'; webdav = 'WebDav' }[$s]
        $services += if ($s -eq 'webdav') { "$nom;http://127.0.0.1:$port;;essai;Motdepasse1;Mes docs" } else { "$nom;127.0.0.1;$port;essai;Motdepasse1;Mes docs" }
        $port++
    }
    Start-Sleep 3
    $arguments = (@('--essai-lecteur', "$t\rapport.txt") + $services | ForEach-Object { "`"$_`"" }) -join ' '
    $p = Start-Process "$t\appli\Cirrova.exe" $arguments -PassThru
    if (-not $p.WaitForExit(480000)) { $p.Kill(); throw 'ÉCHEC : essai trop long' }
    $r = Get-Content "$t\rapport.txt" -Encoding utf8
    $r
    if (-not ($r -match '^ok') -or ($r -match '^ÉCHEC')) {
        Get-ChildItem "$env:APPDATA\Cirrova\journal" -Recurse -Filter *.log | ForEach-Object { Write-Host "--- $($_.FullName)"; Get-Content $_ -Tail 30 }
        throw 'Au moins un essai a échoué'
    }
} finally { $serveurs | Stop-Process -Force -ErrorAction SilentlyContinue }
