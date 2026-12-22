# Dossiers vides sur un vrai lecteur, avec un faux cloud S3 (moto). Un dossier vide est un objet « dossier/ » dans le
# bucket : sans l'option de Cirrova, il doit revenir après sa suppression (preuve que l'essai voit bien le bogue).
# À lancer après Tester-Rclone.ps1, qui installe WinFsp.
. "$PSScriptRoot\Commun.ps1"
$option = '--s3-directory-markers'
Verifie 'option présente dans Montage.cs' ((Get-Content "$PSScriptRoot\..\..\source\Montage.cs" -Raw).Contains("`"$option`","))
$rclone = Join-Path $env:RUNNER_TEMP 'rclone.exe'
RcloneCorrige $rclone
python -m pip install --quiet --disable-pip-version-check 'moto[server,s3]==5.2.7'
if ($LASTEXITCODE -ne 0) { throw 'moto ne s''installe pas' }
$t = Join-Path $env:RUNNER_TEMP ('dossiers-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory $t | Out-Null
@'
import sys, boto3
s = boto3.client("s3", endpoint_url="http://127.0.0.1:5588", aws_access_key_id="essai", aws_secret_access_key="essai", region_name="us-east-1")
seau = sys.argv[2]
if sys.argv[1] == "creer":
    s.create_bucket(Bucket=seau)
    for c in ["vide/", "arbre/", "arbre/sous/", "ancien/", "plein/", "plein/f.txt"]:
        s.put_object(Bucket=seau, Key=c, Body=b"" if c.endswith("/") else b"abc")
else:
    print(" ".join(o["Key"] for o in s.list_objects_v2(Bucket=seau).get("Contents", [])))
'@ | Set-Content "$t\seau.py" -Encoding utf8

$env:RCLONE_CONFIG_CNX_TYPE = 's3'; $env:RCLONE_CONFIG_CNX_PROVIDER = 'Other'
$env:RCLONE_CONFIG_CNX_ENDPOINT = 'http://127.0.0.1:5588'; $env:RCLONE_CONFIG_CNX_REGION = 'us-east-1'
$env:RCLONE_CONFIG_CNX_ACCESS_KEY_ID = 'essai'; $env:RCLONE_CONFIG_CNX_SECRET_ACCESS_KEY = 'essai'
$env:RCLONE_VFS_HANDLE_CACHING = '0s'

function Essai($seau, $lettre, $options) {
    python "$t\seau.py" creer $seau
    if ($LASTEXITCODE -ne 0) { throw 'le faux cloud ne répond pas' }
    $m = Start-Process $rclone ("mount cnx:$seau $lettre --network-mode --vfs-cache-mode full --vfs-write-back 1s --dir-cache-time 8760h " +
        "--use-server-modtime --vfs-fast-fingerprint --attr-timeout 1s --cache-dir `"$t\cache-$seau`" --log-file `"$t\$seau.log`" --log-level INFO " +
        "--rc --rc-addr 127.0.0.1:5589 --rc-no-auth $options") -PassThru -WindowStyle Hidden
    try {
        if (-not (Attendre 30 { Test-Path "$lettre\vide" })) { Get-Content "$t\$seau.log" | Out-Host; throw 'le lecteur ne se monte pas' }
        Remove-Item "$lettre\vide"
        Remove-Item "$lettre\arbre", "$lettre\plein" -Recurse
        Rename-Item "$lettre\ancien" 'renomme'
        New-Item -ItemType Directory "$lettre\nouveau" | Out-Null
        Start-Sleep 3
        foreach ($i in 1..2) {   # deux mises à jour de l'index, comme le fait Cirrova en arrière-plan
            Invoke-RestMethod http://127.0.0.1:5589/vfs/refresh -Method Post -ContentType application/json -Body '{"recursive":"true"}' | Out-Null
            Start-Sleep 2
        }
        [pscustomobject]@{
            Lecteur = (Get-ChildItem "$lettre\" -Recurse -Name | Sort-Object) -join ' '
            Cloud   = [string](python "$t\seau.py" lister $seau)
        }
    } finally { if (-not $m.HasExited) { Stop-Process -Id $m.Id -Force; $m.WaitForExit() } }
}

$s3 = Start-Process python "-c `"from moto.server import main; main(['-p', '5588'])`"" -PassThru -WindowStyle Hidden -RedirectStandardError "$t\s3.log"
try {
    Verifie 'faux cloud démarré' (Attendre 60 { Test-NetConnection 127.0.0.1 -Port 5588 -InformationLevel Quiet -WarningAction SilentlyContinue })
    $sans = Essai 'sans-option' 'V:' ''
    Write-Host "sans l'option : lecteur [$($sans.Lecteur)] cloud [$($sans.Cloud)]"
    Verifie 'sans l''option, le dossier supprimé revient (bogue visible)' ($sans.Lecteur -match '\bvide\b')
    $avec = Essai 'avec-option' 'W:' $option
    Write-Host "avec l'option : lecteur [$($avec.Lecteur)] cloud [$($avec.Cloud)]"
    Verifie 'supprimés et renommé ne reviennent pas, le nouveau reste' ($avec.Lecteur -eq 'nouveau renomme')
    Verifie 'même chose dans le cloud' ($avec.Cloud -eq 'nouveau/ renomme/')
} finally { if (-not $s3.HasExited) { Stop-Process -Id $s3.Id -Force } }
exit 0
