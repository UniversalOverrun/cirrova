namespace Cirrova;

/// <summary>Corbeille cloud : fichiers supprimés d'un lecteur, à restaurer grâce au versioning.</summary>
public sealed class CorbeilleForm : Form
{
    private readonly Config _cfg;
    private readonly Func<string, bool> _estMonte;
    private readonly ComboBox _lecteur = new() { DropDownStyle = ComboBoxStyle.DropDownList, Width = 260 };
    private readonly TextBox _filtre = new() { Width = 220, PlaceholderText = "Rechercher un nom ou un dossier" };
    private readonly DataGridView _grille = new()
    {
        Dock = DockStyle.Fill, ReadOnly = true, AllowUserToAddRows = false, AllowUserToDeleteRows = false,
        AllowUserToResizeRows = false, RowHeadersVisible = false, MultiSelect = true,
        SelectionMode = DataGridViewSelectionMode.FullRowSelect, BackgroundColor = SystemColors.Window,
        BorderStyle = BorderStyle.None, AutoSizeColumnsMode = DataGridViewAutoSizeColumnsMode.Fill,
        CellBorderStyle = DataGridViewCellBorderStyle.SingleHorizontal
    };
    private readonly Button _restaurer = new() { Text = "Restaurer", AutoSize = true, Padding = new Padding(6, 2, 6, 2) };
    private readonly Button _copie = new() { Text = "Enregistrer une copie…", AutoSize = true, Padding = new Padding(6, 2, 6, 2) };
    private readonly Button _actualiser = new() { Text = "Actualiser", AutoSize = true, Padding = new Padding(6, 2, 6, 2) };
    private readonly Label _etat = new() { AutoSize = true, ForeColor = SystemColors.GrayText, Margin = new Padding(3, 10, 3, 3) };
    private readonly LinkLabel _versioning = new() { Dock = DockStyle.Top, AutoSize = false, Height = 26, Padding = new Padding(12, 4, 12, 0) };
    private List<FichierSupprime> _tous = new();
    private List<FichierSupprime> _affiches = new();
    private List<string> _sansVersioning = new();

    public CorbeilleForm(Config cfg, Func<string, bool> estMonte, Connexion? choisi = null)
    {
        (_cfg, _estMonte) = (cfg, estMonte);
        Text = "Cirrova : corbeille cloud";
        Size = new Size(900, 560);
        MinimumSize = new Size(640, 360);
        StartPosition = FormStartPosition.CenterScreen;
        Font = new Font("Segoe UI", 9.5f);
        try { Icon = Icon.ExtractAssociatedIcon(Environment.ProcessPath!); } catch { }

        var lecteurs = cfg.Connexions.Where(c => c.VersionsDisponibles).OrderBy(c => c.Lettre).ToList();
        foreach (var c in lecteurs) _lecteur.Items.Add($"{c.Lecteur} {c.NomAffiche}");
        if (lecteurs.Count > 0) _lecteur.SelectedIndex = Math.Max(0, choisi == null ? 0 : lecteurs.FindIndex(c => c.Id == choisi.Id));
        _lecteur.SelectedIndexChanged += async (_, _) => await ChargerAsync();
        _filtre.TextChanged += (_, _) => Afficher();

        var haut = new FlowLayoutPanel { Dock = DockStyle.Top, AutoSize = true, Padding = new Padding(9, 9, 9, 3) };
        haut.Controls.AddRange(new Control[]
        {
            new Label { Text = "Lecteur :", AutoSize = true, Margin = new Padding(3, 7, 3, 3) }, _lecteur, _filtre, _actualiser
        });

        _grille.Columns.Add("Nom", "Nom");
        _grille.Columns.Add("Dossier", "Dossier d'origine");
        _grille.Columns.Add("Supprime", "Supprimé le");
        _grille.Columns.Add("Taille", "Taille");
        _grille.Columns.Add("Versions", "Versions");
        _grille.Columns[0].FillWeight = 30;
        _grille.Columns[1].FillWeight = 35;
        _grille.Columns[2].FillWeight = 20;
        _grille.Columns[3].FillWeight = 8;
        _grille.Columns[4].FillWeight = 7;
        _grille.Columns[3].DefaultCellStyle.Alignment = DataGridViewContentAlignment.MiddleRight;
        _grille.Columns[4].DefaultCellStyle.Alignment = DataGridViewContentAlignment.MiddleRight;
        _grille.RowTemplate.Height = 26;
        _grille.SelectionChanged += (_, _) => MajBoutons();
        var cadre = new Panel { Dock = DockStyle.Fill, Padding = new Padding(12, 0, 12, 0) };
        cadre.Controls.Add(_grille);

        _versioning.Visible = false;
        _versioning.LinkClicked += async (_, _) => await ActiverVersioningAsync();

        var aide = new Label
        {
            Dock = DockStyle.Bottom, AutoSize = false, Height = 38, Padding = new Padding(12, 4, 12, 0),
            ForeColor = SystemColors.GrayText,
            Text = "Les fichiers supprimés restent récupérables tant que le bucket garde leurs versions (versioning activé). " +
                   "Restaurer remet le fichier à son emplacement d'origine, dans sa dernière version."
        };
        var boutons = new FlowLayoutPanel { Dock = DockStyle.Bottom, AutoSize = true, Padding = new Padding(9, 6, 9, 10) };
        boutons.Controls.AddRange(new Control[] { _restaurer, _copie, _etat });

        Controls.Add(cadre);
        Controls.Add(_versioning);
        Controls.Add(aide);
        Controls.Add(boutons);
        Controls.Add(haut);

        _restaurer.Click += async (_, _) => await RestaurerAsync();
        _copie.Click += async (_, _) => await CopieAsync();
        _actualiser.Click += async (_, _) => await ChargerAsync();
        Shown += async (_, _) => await ChargerAsync();
        MajBoutons();
    }

    private Connexion? Lecteur => _lecteur.SelectedIndex < 0 ? null : _cfg.Connexions.Where(c => c.VersionsDisponibles).OrderBy(c => c.Lettre).ElementAt(_lecteur.SelectedIndex);

    private List<FichierSupprime> Choisis =>
        _grille.SelectedRows.Cast<DataGridViewRow>().Where(r => r.Index < _affiches.Count).Select(r => _affiches[r.Index]).ToList();

    private void MajBoutons(bool occupe = false)
    {
        if (IsDisposed || Disposing) return;
        var n = Choisis.Count;
        _restaurer.Enabled = !occupe && n > 0;
        _copie.Enabled = !occupe && n == 1;
        _actualiser.Enabled = _lecteur.Enabled = !occupe;
        UseWaitCursor = occupe;
    }

    private async Task ChargerAsync()
    {
        if (Lecteur is not { } c) return;
        if (Prerequis.CheminRclone() == null) { _etat.Text = "rclone est introuvable."; return; }
        MajBoutons(occupe: true);
        _etat.Text = "Recherche des fichiers supprimés… (peut prendre une minute sur un gros bucket)";
        _tous = new();
        _sansVersioning = new();
        Afficher();
        try
        {
            foreach (var b in await Corbeille.BucketsAsync(c))
            {
                try
                {
                    var etat = await Corbeille.VersioningAsync(c, b);
                    if (!etat.Contains("Enabled", StringComparison.OrdinalIgnoreCase)) _sansVersioning.Add(b);
                }
                catch { /* certains fournisseurs ne répondent pas : on liste quand même */ }
                _tous.AddRange(await Corbeille.ListerAsync(c, b));
            }
            _etat.Text = _tous.Count switch
            {
                0 => "Aucun fichier supprimé récupérable.",
                1 => "1 fichier supprimé récupérable.",
                var n => $"{n} fichiers supprimés récupérables."
            };
        }
        catch (Exception ex) { _etat.Text = ""; Erreur(ex); }
        finally
        {
            if (IsDisposed || Disposing) { }
            else
            {
            _versioning.Visible = _sansVersioning.Count > 0;
            _versioning.Text = $"Attention : le versioning n'est pas activé sur {string.Join(", ", _sansVersioning)}. " +
                               "Les fichiers supprimés à partir de maintenant seront perdus. Cliquer ici pour l'activer.";
            _versioning.LinkArea = new LinkArea(_versioning.Text.IndexOf("Cliquer", StringComparison.Ordinal), "Cliquer ici pour l'activer".Length);
            Afficher();
            MajBoutons();
            }
        }
    }

    private void Afficher()
    {
        if (IsDisposed || Disposing || _grille.Columns.Count == 0) return;   // fenêtre fermée pendant le chargement
        var f = _filtre.Text.Trim();
        _affiches = string.IsNullOrEmpty(f) ? _tous :
            _tous.Where(x => x.Distant.Contains(f, StringComparison.OrdinalIgnoreCase)).ToList();
        _grille.Rows.Clear();
        var c = Lecteur;
        foreach (var x in _affiches)
        {
            var dossier = c?.RelatifLecteur(x.Dossier + "/_") is { } r ? c.Lecteur + "\\" + Path.GetDirectoryName(r) : x.Dossier;
            _grille.Rows.Add(x.Nom, dossier.TrimEnd('\\') + "\\",
                x.SupprimeLe is { } d ? d.ToString("dd/MM/yyyy HH:mm") : "(inconnu)",
                Versions.Taille(x.ARestaurer.Taille), x.NbVersions);
        }
        MajBoutons();
    }

    private async Task RestaurerAsync()
    {
        if (Lecteur is not { } c) return;
        var choisis = Choisis;
        if (choisis.Count == 0) return;
        MajBoutons(occupe: true);
        var ok = 0;
        var erreurs = new List<string>();
        foreach (var f in choisis)
        {
            _etat.Text = $"Restauration de {f.Nom}…";
            try { await Corbeille.RestaurerAsync(c, f, _estMonte(c.Id)); ok++; _tous.Remove(f); }
            catch (Exception ex) { erreurs.Add($"{f.Nom} : {ex.Message}"); }
        }
        _etat.Text = $"{ok} fichier(s) restauré(s).";
        Afficher();
        if (erreurs.Count > 0)
            MessageBox.Show(this, string.Join("\n", erreurs.Take(15)), "Corbeille cloud", MessageBoxButtons.OK, MessageBoxIcon.Warning);
    }

    private async Task CopieAsync()
    {
        if (Lecteur is not { } c || Choisis is not [var f]) return;
        using var d = new SaveFileDialog
        {
            FileName = f.Nom, InitialDirectory = Environment.GetFolderPath(Environment.SpecialFolder.Desktop),
            Filter = "Tous les fichiers|*.*", Title = "Enregistrer une copie du fichier supprimé"
        };
        if (d.ShowDialog(this) != DialogResult.OK) return;
        MajBoutons(occupe: true);
        _etat.Text = "Téléchargement…";
        try
        {
            await Versions.TelechargerAsync(c, f.Dossier, f.ARestaurer, d.FileName);
            _etat.Text = "Copie enregistrée.";
            System.Diagnostics.Process.Start("explorer.exe", $"/select,\"{d.FileName}\"");
        }
        catch (Exception ex) { _etat.Text = ""; Erreur(ex); }
        finally { MajBoutons(); }
    }

    private async Task ActiverVersioningAsync()
    {
        if (Lecteur is not { } c || _sansVersioning.Count == 0) return;
        if (MessageBox.Show(this,
                $"Activer le versioning sur {string.Join(", ", _sansVersioning)} ?\n\n" +
                "Chaque modification et suppression gardera l'ancienne version. Cela prend de la place en plus dans le bucket " +
                "(facturée par le fournisseur). Une règle de cycle de vie, à créer chez le fournisseur, peut effacer les versions après X jours.",
                "Versioning", MessageBoxButtons.YesNo, MessageBoxIcon.Question) != DialogResult.Yes) return;
        try
        {
            foreach (var b in _sansVersioning.ToList()) { await Corbeille.ActiverVersioningAsync(c, b); _sansVersioning.Remove(b); }
            _versioning.Visible = false;
            MessageBox.Show(this, "Versioning activé.", "Versioning", MessageBoxButtons.OK, MessageBoxIcon.Information);
        }
        catch (Exception ex) { Erreur(ex); }
    }

    private void Erreur(Exception ex)
    {
        if (!IsDisposed) MessageBox.Show(this, ex.Message, "Corbeille cloud", MessageBoxButtons.OK, MessageBoxIcon.Warning);
    }
}
