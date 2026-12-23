namespace Cirrova;

/// <summary>La lettre du lecteur à monter est déjà utilisée : en choisir une autre, ou réessayer après l'avoir libérée.</summary>
public sealed class LettrePriseForm : Form
{
    private readonly ComboBox _lettre = new() { DropDownStyle = ComboBoxStyle.DropDownList, Width = 60, AccessibleName = "Autre lettre" };

    /// <summary>Lettre choisie si la réponse est OK. « Réessayer » répond Retry et garde la lettre actuelle.</summary>
    public string? Lettre => _lettre.SelectedItem?.ToString();

    public LettrePriseForm(Connexion c, string occupant, IEnumerable<string> reservees)
    {
        Text = "Cirrova : lettre déjà utilisée";
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = MinimizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        AutoSize = true;
        AutoSizeMode = AutoSizeMode.GrowAndShrink;
        Padding = new Padding(14);
        Font = new Font("Segoe UI", 9.5f);

        var libres = Lettres.LibresSurCePc(reservees);
        _lettre.Items.AddRange(libres.ToArray());
        _lettre.SelectedItem = Lettres.Choisir(libres, c.Lecteur[..1]);

        var changer = new Button { Text = "Utiliser cette lettre", AutoSize = true, DialogResult = DialogResult.OK, Enabled = libres.Count > 0 };
        var reessayer = new Button { Text = $"Réessayer sur {c.Lecteur}", AutoSize = true, DialogResult = DialogResult.Retry };
        var annuler = new Button { Text = "Ne pas monter", AutoSize = true, DialogResult = DialogResult.Cancel };
        CancelButton = annuler;

        var choix = new FlowLayoutPanel { AutoSize = true, WrapContents = false };
        choix.Controls.AddRange(new Control[]
        {
            new Label { Text = "Choisir une autre lettre :", AutoSize = true, Margin = new Padding(3, 7, 3, 3) }, _lettre, changer
        });
        var boutons = new FlowLayoutPanel { AutoSize = true, WrapContents = false };
        boutons.Controls.AddRange(new Control[] { reessayer, annuler });
        var racine = new FlowLayoutPanel { FlowDirection = FlowDirection.TopDown, AutoSize = true, WrapContents = false };
        racine.Controls.AddRange(new Control[]
        {
            new Label
            {
                AutoSize = true, MaximumSize = new Size(460, 0), Margin = new Padding(3, 3, 3, 10),
                Text = $"« {c.NomAffiche} » n'est pas monté : la lettre {c.Lecteur} est déjà utilisée par {occupant}.\n\n" +
                       $"Choisis une autre lettre, ou libère {c.Lecteur} puis réessaie. Avec une autre lettre, les raccourcis vers {c.Lecteur} ne mèneront plus à ce lecteur."
            },
            choix, boutons
        });
        Controls.Add(racine);
    }
}
