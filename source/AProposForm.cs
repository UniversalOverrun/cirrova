using System.Diagnostics;
using System.Reflection;
using System.Runtime.InteropServices;

namespace Cirrova;

/// <summary>Fenêtre « À propos » : version, signature, composants, emplacements.</summary>
public sealed class AProposForm : Form
{
    private readonly ListView _infos = new()
    {
        View = View.Details, FullRowSelect = true, HeaderStyle = ColumnHeaderStyle.None,
        Width = 600, Height = 330, Margin = new Padding(3, 8, 3, 8)
    };

    public AProposForm(Config cfg, Func<Task> rechercherMaj)
    {
        Text = "À propos de Cirrova";
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = MinimizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        AutoSize = true;
        AutoSizeMode = AutoSizeMode.GrowAndShrink;
        Padding = new Padding(14);
        Font = new Font("Segoe UI", 9.5f);
        try { Icon = Icon.ExtractAssociatedIcon(Environment.ProcessPath!); } catch { }

        var asm = Assembly.GetExecutingAssembly();
        var exe = Environment.ProcessPath ?? "";
        var date = File.Exists(exe) ? File.GetLastWriteTime(exe) : DateTime.MinValue;

        var titre = new Label { Text = "Cirrova", AutoSize = true, Font = new Font("Segoe UI Semibold", 16f) };
        var version = new Label { Text = $"Version {Presence.VersionAppli}", AutoSize = true, Font = new Font("Segoe UI", 11f) };
        var desc = new Label
        {
            Text = "Lecteurs réseau vers tes clouds compatibles S3 (OVHcloud, Storj, autres), visibles dans « Ce PC »,\n" +
                   "avec historique de synchro, verrou entre PC, icônes d'état, corbeille et anciennes versions.",
            AutoSize = true, ForeColor = SystemColors.GrayText, Margin = new Padding(3, 4, 3, 4)
        };

        _infos.Columns.Add("", 170);
        _infos.Columns.Add("", 410);
        var rclone = Prerequis.CheminRclone();
        Ajouter("Version", $"{Presence.VersionAppli} (fichier du {date:dd/MM/yyyy HH:mm})");
        Ajouter("Emplacement", exe);
        Ajouter("Ce PC", $"{Environment.MachineName} · {Environment.UserName}");
        Ajouter("Windows", RuntimeInformation.OSDescription);
        Ajouter(".NET", RuntimeInformation.FrameworkDescription);
        Ajouter("rclone", rclone == null ? "Non installé" : $"{VersionRclone(rclone)} · {rclone}");
        Ajouter("Fichiers vides (0 octet)", RcloneCorrige.Probleme is { } pb ? $"Protection partielle : {pb}" : "Protégé (rclone corrigé)");
        Ajouter("WinFsp", Prerequis.WinFspInstalle() ? "Installé" : "Non installé");
        Ajouter("Lecteurs", $"{cfg.Connexions.Count} configuré(s)");
        Ajouter("Réglages et journaux", Config.Dossier);
        Ajouter("Icônes Explorateur", EtatExplorateur.Activees() ? "Activées" : "Désactivées");
        Ajouter("Verrou entre PC", cfg.VerrouEntrePc ? "Activé" : "Désactivé");
        Ajouter("Mises à jour", cfg.MisesAJour.Resume());
        Ajouter("Site", "https://github.com/" + MiseAJour.Depot);
        Ajouter("Composants", "rclone, version modifiée (licence MIT, © Nick Craig-Wood) · WinFsp (GPLv3 avec exception FLOSS)");
        Ajouter("Conçu avec", "Claude (Anthropic)");

        var copier = new Button { Text = "Copier les infos", AutoSize = true };
        copier.Click += (_, _) =>
        {
            Clipboard.SetText(string.Join(Environment.NewLine,
                _infos.Items.Cast<ListViewItem>().Select(i => $"{i.Text} : {i.SubItems[1].Text}")));
        };
        var maj = new Button { Text = "Rechercher une mise à jour", AutoSize = true };
        maj.Click += async (_, _) => { maj.Enabled = false; try { await rechercherMaj(); } finally { maj.Enabled = true; } };
        var dossier = new Button { Text = "Ouvrir le dossier des réglages", AutoSize = true };
        dossier.Click += (_, _) => Process.Start("explorer.exe", Config.Dossier);
        var fermer = new Button { Text = "Fermer", AutoSize = true, DialogResult = DialogResult.OK };
        CancelButton = fermer;
        AcceptButton = fermer;

        var boutons = new FlowLayoutPanel { AutoSize = true };
        boutons.Controls.AddRange(new Control[] { copier, maj, dossier, fermer });
        var racine = new FlowLayoutPanel { FlowDirection = FlowDirection.TopDown, AutoSize = true, WrapContents = false };
        racine.Controls.AddRange(new Control[] { titre, version, desc, _infos, boutons });
        Controls.Add(racine);
    }

    private void Ajouter(string nom, string valeur) => _infos.Items.Add(new ListViewItem(new[] { nom, valeur }));

    private static string VersionRclone(string rclone)
    {
        try
        {
            using var p = Process.Start(new ProcessStartInfo(rclone, "version")
            {
                UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true
            })!;
            var l = p.StandardOutput.ReadLine() ?? "";
            p.WaitForExit(3000);
            return l.Trim();
        }
        catch { return "?"; }
    }
}
