$ErrorActionPreference = 'Stop'
$Dossier = Join-Path $env:LOCALAPPDATA 'Programs\Cirrova'
$Exe = Join-Path $Dossier 'Cirrova.exe'
$Bureau = Join-Path ([Environment]::GetFolderPath('Desktop')) 'Cirrova.lnk'
$Cle = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\Cirrova'
$Lien = Join-Path $env:APPDATA 'Microsoft\Windows\Start Menu\Programs\Cirrova.lnk'
$Captures = Join-Path (Get-Location) 'captures'

function Verifie($nom, $ok) {
    if (-not $ok) { throw "ÉCHEC : $nom" }
    Write-Host "ok      $nom"
}
function Attendre($secondes, [scriptblock]$condition) {
    $fin = (Get-Date).AddSeconds($secondes)
    while ((Get-Date) -lt $fin) { if (& $condition) { return $true }; Start-Sleep 1 }
    return [bool](& $condition)
}
function AuDemarrage { (Get-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Run' -ErrorAction SilentlyContinue).Cirrova }
function Lance { [bool](Get-Process Cirrova -ErrorAction SilentlyContinue) }
function Installer($fichier, $options = '') { (Start-Process $fichier -ArgumentList "/S $options".Trim() -Wait -PassThru).ExitCode }
function Cible($lien) { (New-Object -ComObject WScript.Shell).CreateShortcut($lien).TargetPath }
function VersionInstallee { [string](Get-Item $Exe).VersionInfo.ProductVersion.Split('+')[0] }
function Capture($nom) {
    Add-Type -AssemblyName System.Windows.Forms, System.Drawing
    New-Item -ItemType Directory -Force $Captures | Out-Null
    $z = [Windows.Forms.SystemInformation]::VirtualScreen
    $b = New-Object Drawing.Bitmap $z.Width, $z.Height
    $g = [Drawing.Graphics]::FromImage($b)
    $g.CopyFromScreen($z.Location, [Drawing.Point]::Empty, $z.Size)
    $b.Save((Join-Path $Captures "$nom.png"))
}
function RcloneCorrige($sortie) {
    $src = [IO.File]::OpenRead((Resolve-Path "$PSScriptRoot\..\..\source\rclone\rclone-corrige.exe.gz"))
    $gz = New-Object IO.Compression.GZipStream $src, ([IO.Compression.CompressionMode]::Decompress)
    $dst = [IO.File]::Create($sortie)
    $gz.CopyTo($dst); $dst.Dispose(); $gz.Dispose()
}
function InstallerWinFsp {
    $msi = Join-Path $env:RUNNER_TEMP 'winfsp.msi'
    Invoke-WebRequest 'https://github.com/winfsp/winfsp/releases/download/v2.1/winfsp-2.1.25156.msi' -OutFile $msi
    if ((Get-FileHash $msi).Hash -ne '073A70E00F77423E34BED98B86E600DEF93393BA5822204FAC57A29324DB9F7A') { throw 'WinFsp : empreinte inattendue' }
    $p = Start-Process msiexec.exe "/i `"$msi`" /qn /norestart" -Wait -PassThru
    if ($p.ExitCode -ne 0) { throw "WinFsp : code $($p.ExitCode)" }
}
function EcrireConfig($maj, $connexions = @()) {
    $d = Join-Path $env:APPDATA 'Cirrova'
    New-Item -ItemType Directory -Force $d | Out-Null
    @{ Connexions = @($connexions); LancerAvecWindows = $true; MisesAJour = $maj } | ConvertTo-Json -Depth 5 | Set-Content (Join-Path $d 'config.json') -Encoding utf8
}
