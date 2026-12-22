param([string]$Appli)
. "$PSScriptRoot\Commun.ps1"
Add-Type @'
using System; using System.Text; using System.Collections.Generic; using System.Runtime.InteropServices;
public static class Fen {
  delegate bool F(IntPtr h, IntPtr l);
  [DllImport("user32.dll")] static extern bool EnumWindows(F f, IntPtr l);
  [DllImport("user32.dll")] static extern bool EnumChildWindows(IntPtr p, F f, IntPtr l);
  [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr h, out uint p);
  [DllImport("user32.dll", CharSet=CharSet.Unicode)] static extern int GetWindowText(IntPtr h, StringBuilder s, int n);
  [DllImport("user32.dll", CharSet=CharSet.Unicode)] static extern int GetClassName(IntPtr h, StringBuilder s, int n);
  [DllImport("user32.dll")] static extern bool IsWindowVisible(IntPtr h);
  static string D(IntPtr h) { var t = new StringBuilder(400); GetWindowText(h, t, 400); var c = new StringBuilder(200); GetClassName(h, c, 200); return (IsWindowVisible(h) ? "visible " : "cachee  ") + c + " | " + t; }
  public static string[] De(int pid) { var r = new List<string>();
    EnumWindows((h, l) => { uint p; GetWindowThreadProcessId(h, out p); if (p == pid) { r.Add(D(h)); EnumChildWindows(h, (e, m) => { r.Add("    " + D(e)); return true; }, IntPtr.Zero); } return true; }, IntPtr.Zero); return r.ToArray(); }
}
'@
$echecs = 0; $essais = 0
$fin = (Get-Date).AddMinutes(7)
while ((Get-Date) -lt $fin -and $echecs -lt 2) {
    $essais++
    Remove-Item "$env:APPDATA\Cirrova", "$env:TEMP\.net" -Recurse -Force -ErrorAction SilentlyContinue
    if ((Installer $Appli) -ne 0) { throw 'installation' }
    EcrireConfig @{ Actives = $true }
    Start-Process $Exe
    $null = Attendre 30 { [bool](AuDemarrage) }
    $attente = if ($essais -eq 1) { 5000 } else { Get-Random -Minimum 3000 -Maximum 6500 }
    Start-Sleep -Milliseconds $attente
    $p = Get-Process Cirrova
    $t = [Diagnostics.Stopwatch]::StartNew()
    $i = Start-Process $Appli -ArgumentList '/S' -PassThru
    if ($p.WaitForExit(20000)) { $ms = $t.ElapsedMilliseconds; $i.WaitForExit(); Write-Host "ok $essais attente $attente ms, fermee en $ms ms, code $($i.ExitCode)" }
    else {
        $echecs++
        Write-Host "ECHEC $essais attente $attente ms : toujours ouverte apres 20 s"
        Get-Process Cirrova | Select-Object Id, StartTime, Responding, MainWindowTitle, CPU | Format-List | Out-String | Write-Host
        [Fen]::De($p.Id) | Write-Host
        & "$env:USERPROFILE\.dotnet\tools\dotnet-stack.exe" report -p $p.Id | Write-Host
        $p.Threads | ForEach-Object { "$($_.Id) $($_.ThreadState) $($_.WaitReason)" } | Write-Host
        if (Test-Path "$env:APPDATA\Cirrova\erreurs.log") { Get-Content "$env:APPDATA\Cirrova\erreurs.log" | Write-Host }
        Stop-Process -Id $p.Id -Force; $i.WaitForExit()
    }
    Start-Process (Join-Path $Dossier 'Desinstaller.exe') -ArgumentList '/S' -Wait
    $null = Attendre 30 { -not (Test-Path $Exe) }
}
Write-Host "TOTAL $essais essais, $echecs echecs"
exit $echecs
