using System.Runtime.InteropServices;

namespace Cirrova;

/// <summary>
/// Fenêtre invisible qui déconseille l'arrêt de Windows tant que des fichiers partent vers le cloud.
/// Windows affiche alors « Cirrova empêche l'arrêt » avec la raison ; l'utilisateur peut
/// toujours choisir « Arrêter quand même » : les fichiers restent dans le cache et partent au prochain démarrage.
/// </summary>
public sealed class ArretWindows : Form
{
    private const int WM_QUERYENDSESSION = 0x0011;
    private const int WM_ENDSESSION = 0x0016;

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    private static extern bool ShutdownBlockReasonCreate(IntPtr hWnd, string pwszReason);
    [DllImport("user32.dll")]
    private static extern bool ShutdownBlockReasonDestroy(IntPtr hWnd);
    [DllImport("kernel32.dll")]
    private static extern bool SetProcessShutdownParameters(uint dwLevel, uint dwFlags);

    private int _enAttente;
    private bool _bloque;

    /// <summary>Appelé quand Windows s'arrête vraiment (pour couper proprement les lecteurs).</summary>
    public event Action? ArretEnCours;

    public ArretWindows()
    {
        // Fenêtre « visible » mais transparente et hors écran : Windows n'affiche la raison
        // de blocage que pour une appli qui a une fenêtre de premier niveau visible.
        FormBorderStyle = FormBorderStyle.None;
        ShowInTaskbar = false;
        StartPosition = FormStartPosition.Manual;
        Location = new Point(-32000, -32000);
        Size = new Size(1, 1);
        Opacity = 0;
        Text = "Cirrova";
        // Demande à être prévenu parmi les premiers, avant que les autres applis se ferment.
        try { SetProcessShutdownParameters(0x3FF, 0); } catch { }
    }

    protected override bool ShowWithoutActivation => true;

    protected override CreateParams CreateParams
    {
        get
        {
            var cp = base.CreateParams;
            cp.ExStyle |= 0x80 | 0x08000000;   // WS_EX_TOOLWINDOW (pas dans Alt+Tab) | WS_EX_NOACTIVATE
            return cp;
        }
    }

    /// <summary>Met à jour le nombre de fichiers pas encore envoyés.</summary>
    public void MajEnvois(int enAttente)
    {
        _enAttente = enAttente;
        if (!IsHandleCreated) return;
        if (enAttente > 0)
        {
            ShutdownBlockReasonCreate(Handle, $"Synchronisation en cours : {enAttente} fichier(s) pas encore envoyé(s) vers le cloud. " +
                                              "Si tu arrêtes quand même, l'envoi reprendra au prochain démarrage.");
            _bloque = true;
        }
        else if (_bloque)
        {
            ShutdownBlockReasonDestroy(Handle);
            _bloque = false;
        }
    }

    protected override void WndProc(ref Message m)
    {
        if (m.Msg == WM_QUERYENDSESSION)
        {
            // FALSE = « pas tout de suite » : Windows montre l'écran avec la raison ci-dessus.
            m.Result = _enAttente > 0 ? IntPtr.Zero : (IntPtr)1;
            return;
        }
        if (m.Msg == WM_ENDSESSION && m.WParam != IntPtr.Zero)
        {
            ArretEnCours?.Invoke();
            m.Result = IntPtr.Zero;
            return;
        }
        base.WndProc(ref m);
    }
}
