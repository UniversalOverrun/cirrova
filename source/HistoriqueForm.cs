namespace Cirrova;

/// <summary>Fenêtre d'historique de synchro : ce PC ou tous les PC, filtrable.</summary>
public sealed class HistoriqueForm : Form
{
    private readonly Config _cfg;
    private readonly ComboBox _lecteur = new() { DropDownStyle = ComboBoxStyle.DropDownList, Width = 200 };
    private readonly DataGridView _grille = new()
    {
        Dock = DockStyle.Fill, ReadOnly = true, AllowUserToAddRows = false, AllowUserToDeleteRows = false,
        RowHeadersVisible = false, SelectionMode = DataGridViewSelectionMode.FullRowSelect,
        AutoSizeColumnsMode = DataGridViewAutoSizeColumnsMode.Fill, BackgroundColor = SystemColors.Window
    };
    private readonly ComboBox _portee = new() { DropDownStyle = ComboBoxStyle.DropDownList, Width = 130 };
    private readonly NumericUpDown _jours = new() { Minimum = 1, Maximum = 45, Value = 7, Width = 60 };
    private readonly TextBox _filtre = new() { Width = 200, PlaceholderText = "Filtrer (fichier, PC, action)" };
    private readonly Label _etat = new() { AutoSize = true, Margin = new Padding(8, 8, 3, 3) };
    private readonly Label _diag = new()
    {
        Dock = DockStyle.Bottom, AutoSize = false, Height = 40, Padding = new Padding(6, 3, 6, 3),
        ForeColor = SystemColors.GrayText
    };
    private List<Evenement> _tous = new();

    public HistoriqueForm(Config cfg)
    {
        _cfg = cfg;
        foreach (var c in cfg.Connexions.OrderBy(c => c.Lettre)) _lecteur.Items.Add($"{c.Lecteur} {c.NomAffiche}");
        if (_lecteur.Items.Count > 0) _lecteur.SelectedIndex = 0;
        _lecteur.SelectedIndexChanged += async (_, _) => await ChargerAsync();
        _portee.SelectedIndexChanged += async (_, _) => await ChargerAsync();
        Text = "Cirrova : historique de synchro";
        Size = new Size(1000, 600);
        StartPosition = FormStartPosition.CenterScreen;
        Font = new Font("Segoe UI", 9.5f);

        _portee.Items.AddRange(new object[] { "Tous les PC", "Ce PC" });
        _portee.SelectedIndex = 0;

        var actualiser = new Button { Text = "Actualiser", AutoSize = true };
        var dossier = new Button { Text = "Ouvrir les journaux", AutoSize = true };
        actualiser.Click += async (_, _) => await ChargerAsync();
        dossier.Click += (_, _) => System.Diagnostics.Process.Start("explorer.exe", Config.Dossier);
        _filtre.TextChanged += (_, _) => Afficher();

        var barre = new FlowLayoutPanel { Dock = DockStyle.Top, AutoSize = true, Padding = new Padding(6) };
        barre.Controls.AddRange(new Control[]
        {
            _lecteur, _portee, new Label { Text = "sur", AutoSize = true, Margin = new Padding(6, 8, 3, 3) }, _jours,
            new Label { Text = "jours", AutoSize = true, Margin = new Padding(3, 8, 6, 3) },
            _filtre, actualiser, dossier, _etat
        });

        _grille.Columns.Add("Date", "Date");
        _grille.Columns.Add("PC", "PC");
        _grille.Columns.Add("Action", "Action");
        _grille.Columns.Add("Fichier", "Fichier");
        _grille.Columns.Add("Detail", "Détail");
        _grille.Columns[0].FillWeight = 14;
        _grille.Columns[1].FillWeight = 12;
        _grille.Columns[2].FillWeight = 12;
        _grille.Columns[3].FillWeight = 32;
        _grille.Columns[4].FillWeight = 30;

        Controls.Add(_grille);
        Controls.Add(_diag);
        Controls.Add(barre);
        Shown += async (_, _) => await ChargerAsync();
    }

    private async Task ChargerAsync()
    {
        if (!IsHandleCreated) return;
        if (_lecteur.SelectedIndex < 0) { _etat.Text = "Aucun lecteur configuré."; return; }
        var cnx = _cfg.Connexions.OrderBy(c => c.Lettre).ElementAt(_lecteur.SelectedIndex);
        var tous = _portee.SelectedIndex == 0;
        var jours = (int)_jours.Value;
        _etat.Text = "Chargement…";
        string? erreurEnvoi = null, erreurRecup = null;
        try
        {
            if (tous)
            {
                erreurEnvoi = await Journal.PublierAsync(cnx);
                erreurRecup = await Journal.RecupererTousAsync(cnx);
            }
            _tous = await Task.Run(() => Journal.Lire(cnx, tous, jours));
            Afficher();
            if (erreurRecup != null) _etat.Text += " (historique des autres PC indisponible)";
            _diag.Text = tous ? Diagnostic(cnx, erreurEnvoi, erreurRecup) : "";
        }
        catch (Exception ex) { _etat.Text = "Erreur : " + ex.Message; }
    }

    /// <summary>Explique d'où vient l'historique partagé : utile quand un PC n'y apparaît pas.</summary>
    private static string Diagnostic(Connexion cnx, string? erreurEnvoi, string? erreurRecup)
    {
        if (cnx.Tous) return "Historique partagé indisponible en mode « tous les buckets » : seul ce PC est affiché.";
        var pcs = Journal.PcPartages(cnx)
            .Select(p => $"{p.Pc} (dernier journal {p.Dernier:dd/MM HH:mm})").ToList();
        var ligne1 = $"Bucket de l'historique : {cnx.BucketJournal} · ce PC : {Environment.MachineName} · " +
                     (erreurEnvoi == null ? "envoi de son historique OK" : "ENVOI IMPOSSIBLE : " + erreurEnvoi);
        var ligne2 = erreurRecup != null ? "Récupération impossible : " + erreurRecup
            : pcs.Count == 0 ? "Aucun PC trouvé dans l'historique partagé."
            : "PC trouvés dans le cloud : " + string.Join(", ", pcs);
        return ligne1 + Environment.NewLine + ligne2;
    }

    private void Afficher()
    {
        if (IsDisposed || Disposing || _grille.Columns.Count == 0) return;   // fenêtre fermée pendant le chargement
        var f = _filtre.Text.Trim();
        var liste = string.IsNullOrEmpty(f) ? _tous : _tous.Where(e =>
            e.Fichier.Contains(f, StringComparison.OrdinalIgnoreCase) ||
            e.PC.Contains(f, StringComparison.OrdinalIgnoreCase) ||
            e.Action.Contains(f, StringComparison.OrdinalIgnoreCase)).ToList();
        _grille.SuspendLayout();
        _grille.Rows.Clear();
        foreach (var e in liste.Take(5000))
        {
            var i = _grille.Rows.Add(e.Date.ToString("dd/MM/yyyy HH:mm:ss"), e.PC, e.Action, e.Fichier, e.Detail);
            if (e.Action == "Erreur") _grille.Rows[i].DefaultCellStyle.ForeColor = Color.Firebrick;
        }
        _grille.ResumeLayout();
        _etat.Text = $"{liste.Count} événement(s)";
    }
}
