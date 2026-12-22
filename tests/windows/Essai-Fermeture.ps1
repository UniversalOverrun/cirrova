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
$fin = (Get-Date).AddMinutes(9)
while ((Get-Date) -lt $fin -and $echecs -lt 3) {
    $essais++
    EcrireConfig @{ Actives = $true }
    $p = Start-Process $Appli -PassThru
    $ev = $null
    $null = Attendre 30 { [Threading.EventWaitHandle]::TryOpenExisting('Cirrova-demande-quitter', [ref]$script:ev) }
    $attente = Get-Random -Minimum 0 -Maximum 7000
    Start-Sleep -Milliseconds $attente
    $t = [Diagnostics.Stopwatch]::StartNew()
    $null = $script:ev.Set(); $script:ev.Dispose()
    if ($p.WaitForExit(20000)) { Write-Host "ok $essais attente $attente ms, fermee en $($t.ElapsedMilliseconds) ms"; continue }
    $echecs++
    Write-Host "ECHEC $essais attente $attente ms : toujours ouverte apres 20 s"
    [Fen]::De($p.Id) | Write-Host
    & "$env:USERPROFILE\.dotnet\tools\dotnet-stack.exe" report -p $p.Id | Write-Host
    if (Test-Path "$env:APPDATA\Cirrova\erreurs.log") { Get-Content "$env:APPDATA\Cirrova\erreurs.log" | Write-Host }
    Stop-Process -Id $p.Id -Force; Start-Sleep 1
}
Write-Host "TOTAL $essais essais, $echecs echecs"
exit $echecs
