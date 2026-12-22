namespace Cirrova;

/// <summary>Réglages des mises à jour : activer ou désactiver, choisir les jours et les plages horaires.</summary>
public sealed class MisesAJourForm : Form
{
    private readonly CheckBox _actives = new() { Text = "Installer automatiquement les nouvelles versions", AutoSize = true };
    private readonly RadioButton _toutMoment = new() { Text = "À tout moment", AutoSize = true };
    private readonly RadioButton _plages = new() { Text = "Seulement pendant ces plages horaires :", AutoSize = true };
    private readonly Dictionary<DayOfWeek, CheckBox> _jours = new();
    private readonly ListBox _liste = new() { Width = 230, Height = 96, IntegralHeight = false, AccessibleName = "Plages horaires" };
    private readonly DateTimePicker _debut = Heure(22), _fin = Heure(6);
    private readonly FlowLayoutPanel _choix = Colonne(), _detail = Colonne();
    private readonly Button _retirer = new() { Text = "Retirer la plage choisie", AutoSize = true };

    public ReglageMaj Resultat { get; private set; }

    private static DateTimePicker Heure(int h) => new()
    {
        Format = DateTimePickerFormat.Custom, CustomFormat = "HH:mm", ShowUpDown = true, Width = 70,
        Value = DateTime.Today.AddHours(h)
    };

    private static FlowLayoutPanel Colonne() => new()
    {
        FlowDirection = FlowDirection.TopDown, AutoSize = true, WrapContents = false, Margin = new Padding(20, 0, 3, 3)
    };

    private static Label Texte(string t) => new() { Text = t, AutoSize = true, Margin = new Padding(3, 7, 3, 3) };

    public MisesAJourForm(ReglageMaj actuel, Func<Task> rechercher)
    {
        Resultat = actuel;
        Text = "Cirrova : mises à jour";
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = MinimizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        AutoSize = true;
        AutoSizeMode = AutoSizeMode.GrowAndShrink;
        Padding = new Padding(14);
        Font = new Font("Segoe UI", 9.5f);

        var jours = new FlowLayoutPanel { AutoSize = true, WrapContents = false };
        foreach (var (jour, nom) in ReglageMaj.Semaine)
            jours.Controls.Add(_jours[jour] = new CheckBox { Text = nom, AutoSize = true, Checked = actuel.Jours.Count == 0 || actuel.Jours.Contains(jour) });

        var ajouter = new Button { Text = "Ajouter", AutoSize = true };
        ajouter.Click += (_, _) => Ajouter();
        _retirer.Click += (_, _) => { if (_liste.SelectedIndex >= 0) _liste.Items.RemoveAt(_liste.SelectedIndex); Activer(); };
        _liste.SelectedIndexChanged += (_, _) => Activer();
        foreach (var p in actuel.Plages) _liste.Items.Add(p);
        var saisie = new FlowLayoutPanel { AutoSize = true, WrapContents = false };
        saisie.Controls.AddRange(new Control[] { Texte("De"), _debut, Texte("à"), _fin, ajouter });

        _detail.Controls.AddRange(new Control[]
        {
            jours, saisie, _liste, _retirer,
            Aide("Une plage peut passer minuit, par exemple de 22:00 à 06:00.\nLe PC doit être allumé et Cirrova lancé pendant la plage.")
        });
        _choix.Controls.AddRange(new Control[] { _toutMoment, _plages, _detail });

        _actives.Checked = actuel.Actives;
        _plages.Checked = actuel.PlagesSeulement;
        _toutMoment.Checked = !actuel.PlagesSeulement;
        _actives.CheckedChanged += (_, _) => Activer();
        _plages.CheckedChanged += (_, _) => Activer();

        var maintenant = new Button { Text = "Rechercher maintenant", AutoSize = true };
        maintenant.Click += async (_, _) =>
        {
            maintenant.Enabled = false;
            try { await rechercher(); } finally { if (!IsDisposed) maintenant.Enabled = true; }
        };
        var ok = new Button { Text = "Enregistrer", AutoSize = true };
        ok.Click += (_, _) => Valider();
        var annuler = new Button { Text = "Annuler", AutoSize = true, DialogResult = DialogResult.Cancel };
        AcceptButton = ok;
        CancelButton = annuler;
        var boutons = new FlowLayoutPanel { AutoSize = true, WrapContents = false, Margin = new Padding(0, 10, 0, 0) };
        boutons.Controls.AddRange(new Control[] { ok, annuler, maintenant });

        var racine = new FlowLayoutPanel { FlowDirection = FlowDirection.TopDown, AutoSize = true, WrapContents = false };
        racine.Controls.AddRange(new Control[]
        {
            Texte($"Version installée : {Presence.VersionAppli}"), _actives, _choix,
            Aide("Une mise à jour attend toujours la fin des envois. Tu es prévenu 60 secondes avant et tu peux la reporter."),
            boutons
        });
        Controls.Add(racine);
        Activer();
    }

    private static Label Aide(string t) => new() { Text = t, AutoSize = true, ForeColor = SystemColors.GrayText, Margin = new Padding(3, 6, 3, 3) };

    private void Activer()
    {
        _choix.Enabled = _actives.Checked;
        _detail.Enabled = _plages.Checked;
        _retirer.Enabled = _liste.SelectedIndex >= 0;
    }

    private void Ajouter()
    {
        var p = new PlageHoraire { Debut = _debut.Value.ToString("HH:mm"), Fin = _fin.Value.ToString("HH:mm") };
        if (_liste.Items.Cast<PlageHoraire>().Any(x => x.Debut == p.Debut && x.Fin == p.Fin)) return;
        _liste.Items.Add(p);
    }

    private void Valider()
    {
        var r = new ReglageMaj
        {
            Actives = _actives.Checked,
            PlagesSeulement = _plages.Checked,
            Jours = _jours.Where(j => j.Value.Checked).Select(j => j.Key).ToList(),
            Plages = _liste.Items.Cast<PlageHoraire>().ToList()
        };
        if (r is { Actives: true, PlagesSeulement: true } && (r.Plages.Count == 0 || r.Jours.Count == 0))
        {
            MessageBox.Show(this, r.Plages.Count == 0
                    ? "Ajoute au moins une plage horaire, ou choisis « À tout moment »."
                    : "Coche au moins un jour, ou choisis « À tout moment ».",
                Text, MessageBoxButtons.OK, MessageBoxIcon.Information);
            return;
        }
        Resultat = r;
        DialogResult = DialogResult.OK;
    }
}

/// <summary>Petite fenêtre près de l'horloge : la mise à jour démarre dans 60 secondes, sauf si on la reporte.</summary>
public sealed class CompteAReboursForm : Form
{
    private int _reste = 60;
    private readonly System.Windows.Forms.Timer _minuteur = new() { Interval = 1000 };

    public CompteAReboursForm(string version)
    {
        Text = "Mise à jour de Cirrova";
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = MinimizeBox = false;
        TopMost = true;
        ShowInTaskbar = false;
        StartPosition = FormStartPosition.Manual;
        AutoSize = true;
        AutoSizeMode = AutoSizeMode.GrowAndShrink;
        Padding = new Padding(12);
        Font = new Font("Segoe UI", 9.5f);

        var texte = new Label { AutoSize = true, Margin = new Padding(3, 3, 3, 8) };
        void Maj() => texte.Text = $"Cirrova {version} va s'installer dans {_reste} s.\nTes lecteurs seront coupés quelques secondes, puis reviendront tout seuls.";
        Maj();
        var installer = new Button { Text = "Installer maintenant", AutoSize = true, DialogResult = DialogResult.OK };
        var plusTard = new Button { Text = "Reporter de 4 heures", AutoSize = true, DialogResult = DialogResult.Cancel };
        CancelButton = plusTard;
        var boutons = new FlowLayoutPanel { AutoSize = true, WrapContents = false };
        boutons.Controls.AddRange(new Control[] { installer, plusTard });
        var racine = new FlowLayoutPanel { FlowDirection = FlowDirection.TopDown, AutoSize = true, WrapContents = false };
        racine.Controls.AddRange(new Control[] { texte, boutons });
        Controls.Add(racine);

        _minuteur.Tick += (_, _) => { if (--_reste <= 0) DialogResult = DialogResult.OK; else Maj(); };
        Load += (_, _) =>
        {
            var zone = Screen.PrimaryScreen?.WorkingArea ?? SystemInformation.WorkingArea;
            Location = new Point(zone.Right - Width - 12, zone.Bottom - Height - 12);
            _minuteur.Start();
        };
        FormClosed += (_, _) => _minuteur.Dispose();
    }

    // N'interrompt pas la frappe en cours : la fenêtre s'affiche sans prendre le clavier.
    protected override bool ShowWithoutActivation => true;
}
