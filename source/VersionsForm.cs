namespace Cirrova;

/// <summary>Fenêtre « Anciennes versions » d'un fichier : ouvrir, enregistrer une copie, restaurer.</summary>
public sealed class VersionsForm : Form
{
    private readonly Connexion _cnx;
    private readonly string _dossier, _nom, _chemin;
    private List<VersionFichier> _versions = new();

    private readonly DataGridView _grille = new()
    {
        Dock = DockStyle.Fill, ReadOnly = true, AllowUserToAddRows = false, AllowUserToDeleteRows = false,
        AllowUserToResizeRows = false, RowHeadersVisible = false, MultiSelect = false,
        SelectionMode = DataGridViewSelectionMode.FullRowSelect, BackgroundColor = SystemColors.Window,
        BorderStyle = BorderStyle.None, AutoSizeColumnsMode = DataGridViewAutoSizeColumnsMode.Fill,
        CellBorderStyle = DataGridViewCellBorderStyle.SingleHorizontal
    };
    private readonly Button _ouvrir = new() { Text = "Ouvrir", AutoSize = true, Padding = new Padding(6, 2, 6, 2) };
    private readonly Button _copie = new() { Text = "Enregistrer une copie…", AutoSize = true, Padding = new Padding(6, 2, 6, 2) };
    private readonly Button _restaurer = new() { Text = "Restaurer cette version", AutoSize = true, Padding = new Padding(6, 2, 6, 2) };
    private readonly Button _fermer = new() { Text = "Fermer", AutoSize = true, Padding = new Padding(6, 2, 6, 2) };
    private readonly Label _etat = new() { AutoSize = true, ForeColor = SystemColors.GrayText, Margin = new Padding(3, 10, 3, 3) };

    public VersionsForm(Connexion cnx, string dossier, string nom, string chemin)
    {
        (_cnx, _dossier, _nom, _chemin) = (cnx, dossier, nom, chemin);
        Text = $"Anciennes versions : {nom}";
        Size = new Size(640, 460);
        MinimumSize = new Size(520, 340);
        StartPosition = FormStartPosition.CenterScreen;
        Font = new Font("Segoe UI", 9.5f);
        ShowInTaskbar = true;
        try { Icon = Icon.ExtractAssociatedIcon(Environment.ProcessPath!); } catch { }

        // En-tête : nom du fichier en gras, puis son emplacement.
        var entete = new TableLayoutPanel { Dock = DockStyle.Top, AutoSize = true, ColumnCount = 1, Padding = new Padding(12, 10, 12, 6) };
        entete.Controls.Add(new Label { Text = nom, AutoSize = true, Font = new Font("Segoe UI Semibold", 12f) });
        entete.Controls.Add(new Label
        {
            Text = $"{cnx.NomAffiche} ({cnx.Lecteur})  ·  {Path.GetDirectoryName(chemin)}",
            AutoSize = true, ForeColor = SystemColors.GrayText, Margin = new Padding(3, 2, 3, 6)
        });

        _grille.Columns.Add("Date", "Enregistrée le");
        _grille.Columns.Add("Taille", "Taille");
        _grille.Columns.Add("Etat", "");
        _grille.Columns[0].FillWeight = 50;
        _grille.Columns[1].FillWeight = 20;
        _grille.Columns[2].FillWeight = 30;
        _grille.Columns[1].DefaultCellStyle.Alignment = DataGridViewContentAlignment.MiddleRight;
        _grille.ColumnHeadersDefaultCellStyle.Font = new Font("Segoe UI", 9f, FontStyle.Bold);
        _grille.EnableHeadersVisualStyles = true;
        _grille.RowTemplate.Height = 28;
        _grille.SelectionChanged += (_, _) => MajBoutons();
        _grille.CellDoubleClick += async (_, e) => { if (e.RowIndex >= 0) await OuvrirAsync(); };
        var cadre = new Panel { Dock = DockStyle.Fill, Padding = new Padding(12, 0, 12, 0) };
        cadre.Controls.Add(_grille);

        var aide = new Label
        {
            Dock = DockStyle.Bottom, AutoSize = false, Height = 38, Padding = new Padding(12, 4, 12, 0),
            ForeColor = SystemColors.GrayText,
            Text = "Restaurer remet la version choisie à la place du fichier. La version actuelle n'est pas perdue : " +
                   "elle rejoint la liste des anciennes versions."
        };

        var boutons = new FlowLayoutPanel { Dock = DockStyle.Bottom, AutoSize = true, Padding = new Padding(9, 6, 9, 10) };
        boutons.Controls.AddRange(new Control[] { _ouvrir, _copie, _restaurer, _etat });
        var droite = new FlowLayoutPanel { Dock = DockStyle.Right, AutoSize = true, Padding = new Padding(0, 6, 9, 10) };
        droite.Controls.Add(_fermer);
        var bas = new Panel { Dock = DockStyle.Bottom, Height = 48 };
        bas.Controls.Add(boutons);
        bas.Controls.Add(droite);
        boutons.Dock = DockStyle.Fill;

        Controls.Add(cadre);
        Controls.Add(aide);
        Controls.Add(bas);
        Controls.Add(entete);

        _ouvrir.Click += async (_, _) => await OuvrirAsync();
        _copie.Click += async (_, _) => await CopieAsync();
        _restaurer.Click += async (_, _) => await RestaurerAsync();
        _fermer.Click += (_, _) => Close();
        CancelButton = _fermer;
        Shown += async (_, _) => await ChargerAsync();
        MajBoutons();
    }

    /// <summary>Ouvre la fenêtre pour un fichier d'un lecteur, ou explique pourquoi c'est impossible.</summary>
    public static VersionsForm? Pour(Config cfg, string chemin)
    {
        if (Versions.Localiser(cfg, chemin) is not { } l)
        {
            MessageBox.Show("Ce fichier n'est pas sur un lecteur Cirrova.", "Anciennes versions",
                MessageBoxButtons.OK, MessageBoxIcon.Information);
            return null;
        }
        if (!l.Cnx.VersionsDisponibles)
        {
            MessageBox.Show(Connexion.SansVersions, "Anciennes versions", MessageBoxButtons.OK, MessageBoxIcon.Information);
            return null;
        }
        if (Prerequis.CheminRclone() == null)
        {
            MessageBox.Show("rclone est introuvable : lance Cirrova une fois pour l'installer.", "Anciennes versions",
                MessageBoxButtons.OK, MessageBoxIcon.Warning);
            return null;
        }
        return new VersionsForm(l.Cnx, l.Dossier, l.Nom, chemin);
    }

    private VersionFichier? Choisie =>
        _grille.SelectedRows.Count == 1 && _grille.SelectedRows[0].Index < _versions.Count ? _versions[_grille.SelectedRows[0].Index] : null;

    private void MajBoutons(bool occupe = false)
    {
        if (IsDisposed || Disposing) return;
        var v = Choisie;
        _ouvrir.Enabled = !occupe && v != null;
        _copie.Enabled = !occupe && v != null;
        _restaurer.Enabled = !occupe && v is { Actuelle: false };
        UseWaitCursor = occupe;
    }

    private async Task ChargerAsync()
    {
        _etat.Text = "Recherche des versions…";
        MajBoutons(occupe: true);
        try
        {
            _versions = await Versions.ListerAsync(_cnx, _dossier, _nom);
            if (IsDisposed || Disposing || _grille.Columns.Count == 0) return;   // fenêtre fermée pendant le chargement
            _grille.Rows.Clear();
            foreach (var v in _versions)
            {
                var i = _grille.Rows.Add(v.Date == DateTime.MinValue ? "" : v.Date.ToString("dddd d MMMM yyyy, HH:mm:ss"),
                    Versions.Taille(v.Taille), v.Actuelle ? "Version actuelle" : "");
                if (v.Actuelle) _grille.Rows[i].DefaultCellStyle.Font = new Font(Font, FontStyle.Bold);
            }
            var anciennes = _versions.Count(v => !v.Actuelle);
            _etat.Text = anciennes switch
            {
                0 => "Aucune ancienne version (versioning désactivé sur le bucket, ou fichier jamais modifié).",
                1 => "1 ancienne version.",
                _ => $"{anciennes} anciennes versions."
            };
            if (_grille.Rows.Count > 1) _grille.Rows[1].Selected = true;   // la plus récente des anciennes
        }
        catch (Exception ex) { _etat.Text = ""; Erreur(ex); }
        finally { MajBoutons(); }
    }

    private async Task OuvrirAsync()
    {
        if (Choisie is not { } v) return;
        MajBoutons(occupe: true);
        _etat.Text = "Téléchargement…";
        try
        {
            // Copie temporaire en lecture seule : on regarde sans risquer de modifier le fichier du cloud.
            var f = Path.Combine(Versions.DossierTemporaire(), Versions.NomCopie(_nom, v));
            await Versions.TelechargerAsync(_cnx, _dossier, v, f);
            File.SetAttributes(f, FileAttributes.ReadOnly);
            System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(f) { UseShellExecute = true });
            _etat.Text = "Copie ouverte en lecture seule.";
        }
        catch (Exception ex) { _etat.Text = ""; Erreur(ex); }
        finally { MajBoutons(); }
    }

    private async Task CopieAsync()
    {
        if (Choisie is not { } v) return;
        using var d = new SaveFileDialog
        {
            FileName = Versions.NomCopie(_nom, v),
            InitialDirectory = Environment.GetFolderPath(Environment.SpecialFolder.Desktop),
            Filter = "Tous les fichiers|*.*",
            Title = "Enregistrer une copie de cette version"
        };
        if (d.ShowDialog(this) != DialogResult.OK) return;
        MajBoutons(occupe: true);
        _etat.Text = "Téléchargement…";
        try
        {
            await Versions.TelechargerAsync(_cnx, _dossier, v, d.FileName);
            _etat.Text = "Copie enregistrée.";
            System.Diagnostics.Process.Start("explorer.exe", $"/select,\"{d.FileName}\"");
        }
        catch (Exception ex) { _etat.Text = ""; Erreur(ex); }
        finally { MajBoutons(); }
    }

    private async Task RestaurerAsync()
    {
        if (Choisie is not { Actuelle: false } v) return;
        if (MessageBox.Show(this,
                $"Remettre « {_nom} » tel qu'il était le {v.Date:dd/MM/yyyy à HH:mm} ?\n\n" +
                "La version actuelle sera gardée dans les anciennes versions.",
                "Restaurer une version", MessageBoxButtons.YesNo, MessageBoxIcon.Question) != DialogResult.Yes) return;
        MajBoutons(occupe: true);
        _etat.Text = "Restauration…";
        try
        {
            await Versions.RestaurerAsync(_cnx, _dossier, _nom, v, _chemin);
            _etat.Text = "Version restaurée.";
            // Laisse le temps à l'envoi (5 s) avant de relire la liste.
            await Task.Delay(TimeSpan.FromSeconds(8));
            await ChargerAsync();
        }
        catch (Exception ex) { _etat.Text = ""; Erreur(ex); MajBoutons(); }
    }

    private void Erreur(Exception ex)
    {
        if (!IsDisposed) MessageBox.Show(this, ex.Message, "Anciennes versions", MessageBoxButtons.OK, MessageBoxIcon.Warning);
    }
}
