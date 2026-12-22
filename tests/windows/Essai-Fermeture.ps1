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
function Etat($quand) {
    Write-Host "--- $quand"
    Get-CimInstance Win32_Process -Filter "Name='Cirrova.exe'" | ForEach-Object {
        $pere = Get-CimInstance Win32_Process -Filter "ProcessId=$($_.ParentProcessId)"
        Write-Host "PROCESSUS $($_.ProcessId) lance a $($_.CreationDate.ToString('HH:mm:ss.fff')) par $($pere.Name) : $($_.CommandLine)"
        [Fen]::De($_.ProcessId) | Where-Object { $_ -match '^\s*visible' } | Write-Host
    }
}
if ((Installer $Appli) -ne 0) { throw 'installation' }
EcrireConfig @{ Actives = $true }
Start-Process $Exe
$null = Attendre 30 { [bool](AuDemarrage) }
Start-Sleep 5
Etat 'avant la demande'
$i = Start-Process $Appli -ArgumentList '/S' -PassThru
$ok = $i.WaitForExit(20000)
Etat 'apres la demande'
Write-Host "PREMIER LANCEMENT : $(if ($ok) { 'ferme' } else { 'BLOQUE' })"
Get-Process Cirrova, $i.ProcessName -ErrorAction SilentlyContinue | Stop-Process -Force
Start-Sleep 2
# Deuxieme lancement volontaire.
$null = Installer $Appli
Start-Process $Exe; Start-Sleep 5; Start-Process $Exe; Start-Sleep 3
$i = Start-Process $Appli -ArgumentList '/S' -PassThru
Write-Host "DEUX LANCEMENTS : $(if ($i.WaitForExit(20000)) { "ferme, code $($i.ExitCode)" } else { 'BLOQUE' })"
Etat 'apres deux lancements'
Get-Process Cirrova, $i.ProcessName -ErrorAction SilentlyContinue | Stop-Process -Force
exit 0
