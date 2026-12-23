namespace Cirrova;

/// <summary>Liste des lecteurs : ajouter, modifier, supprimer, lancement avec Windows.</summary>
public sealed class LecteursForm : Form
{
    private readonly Config _cfg;
    private readonly Func<string, bool> _estMonte;
    private readonly ListView _liste = new()
    {
        View = View.Details, FullRowSelect = true, MultiSelect = false, HideSelection = false,
        Width = 640, Height = 220
    };
    private readonly CheckBox _windows = new() { Text = "Lancer Cirrova avec Windows", AutoSize = true };

    public bool Modifie { get; private set; }

    public LecteursForm(Config cfg, Func<string, bool> estMonte)
    {
        _cfg = cfg;
        _estMonte = estMonte;
        Text = "Cirrova : lecteurs réseau";
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = MinimizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        AutoSize = true;
        AutoSizeMode = AutoSizeMode.GrowAndShrink;
        Padding = new Padding(12);
        Font = new Font("Segoe UI", 9.5f);

        _liste.Columns.Add("Lecteur", 70);
        _liste.Columns.Add("Nom affiché", 190);
        _liste.Columns.Add("Fournisseur", 100);
        _liste.Columns.Add("Bucket ou dossier", 160);
        _liste.Columns.Add("État", 100);
        _windows.Checked = cfg.LancerAvecWindows;
        _windows.CheckedChanged += (_, _) => { _cfg.LancerAvecWindows = _windows.Checked; Sauver(); Demarrage.Appliquer(_windows.Checked); };

        var ajouter = new Button { Text = "Ajouter…", AutoSize = true };
        var modifier = new Button { Text = "Modifier…", AutoSize = true };
        var supprimer = new Button { Text = "Supprimer", AutoSize = true };
        var fermer = new Button { Text = "Fermer", AutoSize = true, DialogResult = DialogResult.OK };
        ajouter.Click += (_, _) => Ajouter();
        modifier.Click += (_, _) => ModifierSelection();
        supprimer.Click += (_, _) => SupprimerSelection();
        _liste.DoubleClick += (_, _) => ModifierSelection();
        CancelButton = fermer;

        var boutons = new FlowLayoutPanel { AutoSize = true };
        boutons.Controls.AddRange(new Control[] { ajouter, modifier, supprimer, fermer });
        var racine = new FlowLayoutPanel { FlowDirection = FlowDirection.TopDown, AutoSize = true, WrapContents = false };
        racine.Controls.AddRange(new Control[]
        {
            new Label { Text = "Chaque lecteur apparaît dans « Ce PC » sous Emplacements réseau.", AutoSize = true },
            _liste, _windows, boutons
        });
        Controls.Add(racine);
        Remplir();
    }

    private void Remplir()
    {
        _liste.Items.Clear();
        foreach (var c in _cfg.Connexions.OrderBy(c => c.Lettre))
        {
            var it = new ListViewItem(new[]
            {
                c.Lecteur, c.NomAffiche, Connexion.NomFournisseur(c.Fournisseur), c.Contenu,
                _estMonte(c.Id) ? "connecté" : "déconnecté"
            }) { Tag = c };
            _liste.Items.Add(it);
        }
    }

    private Connexion? Selection => _liste.SelectedItems.Count == 1 ? _liste.SelectedItems[0].Tag as Connexion : null;

    private void Ajouter()
    {
        var nouveau = new Connexion
        {
            Fournisseur = _cfg.Connexions.Count == 0 ? Fournisseur.OVH : Fournisseur.Storj,
            NomAffiche = _cfg.Connexions.Count == 0 ? "Cirrova" : "Cloud Storj",
            Lettre = "S"
        };
        using var f = new ConnexionForm(nouveau, _cfg.Connexions, nouveau: true);
        if (f.ShowDialog(this) != DialogResult.OK) return;
        _cfg.Connexions.Add(f.Resultat);
        Sauver();
    }

    private void ModifierSelection()
    {
        if (Selection is not { } c) return;
        using var f = new ConnexionForm(c, _cfg.Connexions.Where(x => x.Id != c.Id).ToList(), nouveau: false, monte: _estMonte(c.Id));
        if (f.ShowDialog(this) != DialogResult.OK) return;
        var i = _cfg.Connexions.FindIndex(x => x.Id == c.Id);
        _cfg.Connexions[i] = f.Resultat;
        Sauver();
        if (_estMonte(c.Id))
            MessageBox.Show(this, "Démonte puis remonte ce lecteur pour appliquer les changements.", Text,
                MessageBoxButtons.OK, MessageBoxIcon.Information);
    }

    private void SupprimerSelection()
    {
        if (Selection is not { } c) return;
        if (_estMonte(c.Id))
        {
            MessageBox.Show(this, "Démonte ce lecteur avant de le supprimer.", Text, MessageBoxButtons.OK, MessageBoxIcon.Information);
            return;
        }
        if (MessageBox.Show(this, $"Supprimer le lecteur « {c.NomAffiche} » de cet ordinateur ?\n\nLes fichiers dans le cloud ne sont pas touchés.",
                Text, MessageBoxButtons.YesNo, MessageBoxIcon.Question) != DialogResult.Yes) return;
        _cfg.Connexions.RemoveAll(x => x.Id == c.Id);
        Identifiants.Supprimer(c.Cible);
        if (!c.EstS3) Comptes.Supprimer(c);
        Sauver();
    }

    private void Sauver()
    {
        _cfg.Enregistrer();
        Modifie = true;
        Remplir();
    }
}
