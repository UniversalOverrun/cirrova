using System.Text.Json;

namespace Cirrova;

/// <summary>Ce que la fenêtre d'état sait d'un lecteur.</summary>
public sealed record InfosLecteur(Connexion Cnx, Montage? Montage, SuiviCache? Suivi, GestionVerrous? Verrous);

/// <summary>
/// Fenêtre d'état : par lecteur, envois en cours, vitesse, place du cache ; transferts en cours ;
/// fichiers verrouillés ; PC qui utilisent les lecteurs (version, clé). Rafraîchie chaque seconde.
/// </summary>
public sealed class EtatForm : Form
{
    private readonly Func<List<InfosLecteur>> _infos;
    private readonly Config _cfg;
    private readonly System.Windows.Forms.Timer _minuteur = new() { Interval = 1000 };
    private readonly ListView _lecteurs = Liste(("Lecteur", 190), ("État", 110), ("Envois", 150), ("Vitesse", 90), ("Cache utilisé", 170), ("Disque du cache", 120), ("Index", 90));
    private readonly ListView _transferts = Liste(("Fichier", 380), ("Lecteur", 70), ("Avancement", 90), ("Vitesse", 90), ("Taille", 90), ("Reste", 80));
    private readonly ListView _verrous = Liste(("Fichier", 380), ("Ouvert sur", 140), ("Par", 110), ("Depuis", 80), ("Lecteur", 70));
    private readonly ListView _pc = Liste(("PC", 160), ("Lecteur", 150), ("Version", 70), ("Clé utilisée", 90), ("État", 210), ("Dernière activité", 130));
    private readonly Label _resume = new() { AutoSize = true, Font = new Font("Segoe UI Semibold", 11f), Margin = new Padding(3, 6, 3, 6) };
    private readonly Label _etatPc = new() { AutoSize = true, ForeColor = SystemColors.GrayText, Margin = new Padding(3, 8, 3, 3) };
    private int _tour;

    public EtatForm(Config cfg, Func<List<InfosLecteur>> infos, Action corbeille, Action historique)
    {
        (_cfg, _infos) = (cfg, infos);
        Text = "Cirrova : état de la synchro";
        Size = new Size(940, 720);
        MinimumSize = new Size(700, 500);
        StartPosition = FormStartPosition.CenterScreen;
        Font = new Font("Segoe UI", 9.5f);
        try { Icon = Icon.ExtractAssociatedIcon(Environment.ProcessPath!); } catch { }

        var boutonCorbeille = new Button { Text = "Corbeille cloud…", AutoSize = true };
        var boutonHistorique = new Button { Text = "Historique…", AutoSize = true };
        var boutonPc = new Button { Text = "Actualiser la liste des PC", AutoSize = true };
        boutonCorbeille.Click += (_, _) => corbeille();
        boutonHistorique.Click += (_, _) => historique();
        boutonPc.Click += async (_, _) => await ChargerPcAsync();

        var haut = new FlowLayoutPanel { Dock = DockStyle.Top, AutoSize = true, Padding = new Padding(9, 6, 9, 0) };
        haut.Controls.AddRange(new Control[] { _resume, boutonCorbeille, boutonHistorique });

        var grille = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 1, RowCount = 8, Padding = new Padding(12, 0, 12, 6) };
        grille.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        grille.RowStyles.Add(new RowStyle(SizeType.Percent, 25));
        grille.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        grille.RowStyles.Add(new RowStyle(SizeType.Percent, 25));
        grille.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        grille.RowStyles.Add(new RowStyle(SizeType.Percent, 25));
        grille.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        grille.RowStyles.Add(new RowStyle(SizeType.Percent, 25));
        grille.Controls.Add(Titre("Lecteurs"));
        grille.Controls.Add(_lecteurs);
        grille.Controls.Add(Titre("Envois et téléchargements en cours"));
        grille.Controls.Add(_transferts);
        grille.Controls.Add(Titre("Fichiers ouverts sur un autre PC (verrou)"));
        grille.Controls.Add(_verrous);
        var lignePc = new FlowLayoutPanel { AutoSize = true, Margin = Padding.Empty };
        lignePc.Controls.AddRange(new Control[] { Titre("PC qui utilisent ces lecteurs"), boutonPc, _etatPc });
        grille.Controls.Add(lignePc);
        grille.Controls.Add(_pc);
        Controls.Add(grille);
        Controls.Add(haut);

        _minuteur.Tick += async (_, _) => await MajAsync();
        Shown += async (_, _) => { await MajAsync(); _minuteur.Start(); await ChargerPcAsync(); };
        FormClosed += (_, _) => _minuteur.Dispose();
    }

    private static Label Titre(string t) => new() { Text = t, AutoSize = true, Font = new Font("Segoe UI Semibold", 9.5f), Margin = new Padding(0, 10, 3, 3) };

    private static ListView Liste(params (string Nom, int Largeur)[] colonnes)
    {
        var l = new ListView { View = View.Details, FullRowSelect = true, Dock = DockStyle.Fill, HeaderStyle = ColumnHeaderStyle.Nonclickable };
        foreach (var (n, w) in colonnes) l.Columns.Add(n, w);
        return l;
    }

    private static void Remplir(ListView l, List<string[]> lignes, Func<int, bool>? gris = null)
    {
        if (l.IsDisposed || l.Disposing) return;   // fenêtre fermée pendant la mise à jour
        l.BeginUpdate();
        while (l.Items.Count > lignes.Count) l.Items.RemoveAt(l.Items.Count - 1);
        for (var i = 0; i < lignes.Count; i++)
        {
            if (i >= l.Items.Count) l.Items.Add(new ListViewItem(lignes[i]));
            else
            {
                var it = l.Items[i];
                for (var j = 0; j < lignes[i].Length; j++)
                {
                    if (j >= it.SubItems.Count) it.SubItems.Add(lignes[i][j]);
                    else if (it.SubItems[j].Text != lignes[i][j]) it.SubItems[j].Text = lignes[i][j];
                }
            }
        }
        for (var i = 0; gris != null && i < lignes.Count; i++) l.Items[i].ForeColor = gris(i) ? SystemColors.GrayText : l.ForeColor;
        l.EndUpdate();
    }

    public static string Debit(double octetsParSeconde) => octetsParSeconde < 1 ? "—" : Versions.Taille((long)octetsParSeconde) + "/s";

    private async Task MajAsync()
    {
        if (++_tour % 60 == 0) _ = ChargerPcAsync();
        var lecteurs = new List<string[]>();
        var transferts = new List<string[]>();
        var verrous = new List<string[]>();
        int totalEnvois = 0, montes = 0;
        double vitesseTotale = 0;
        foreach (var i in _infos())
        {
            var c = i.Cnx;
            var m = i.Montage;
            var nom = $"{c.NomAffiche} ({c.Lecteur})";
            if (m is not { Monte: true })
            {
                lecteurs.Add(new[] { nom, "Déconnecté", "", "", CacheTexte(c, null, null), DisqueLibre(c), "" });
                continue;
            }
            montes++;
            long? utilise = null; int? fichiers = null;
            int enCours = 0, enAttente = 0;
            double vitesse = 0;
            try
            {
                using (var vfs = JsonDocument.Parse(await m.AppelRcAsync("vfs/stats")))
                    if (vfs.RootElement.TryGetProperty("diskCache", out var dc))
                    {
                        utilise = dc.TryGetProperty("bytesUsed", out var b) ? b.GetInt64() : null;
                        fichiers = dc.TryGetProperty("files", out var f) ? f.GetInt32() : null;
                        enCours = dc.TryGetProperty("uploadsInProgress", out var u) ? u.GetInt32() : 0;
                        enAttente = dc.TryGetProperty("uploadsQueued", out var q) ? q.GetInt32() : 0;
                    }
                using var st = JsonDocument.Parse(await m.AppelRcAsync("core/stats"));
                var r = st.RootElement;
                if (r.TryGetProperty("transferring", out var tr) && tr.ValueKind == JsonValueKind.Array)
                    foreach (var t in tr.EnumerateArray())
                    {
                        var n = t.TryGetProperty("name", out var nn) ? nn.GetString() ?? "" : "";
                        var pct = t.TryGetProperty("percentage", out var p) ? p.GetInt32() : 0;
                        var v = t.TryGetProperty("speedAvg", out var sa) ? sa.GetDouble() : 0;
                        var taille = t.TryGetProperty("size", out var sz) ? sz.GetInt64() : 0;
                        var eta = t.TryGetProperty("eta", out var e) && e.ValueKind == JsonValueKind.Number ? TimeSpan.FromSeconds(e.GetDouble()) : (TimeSpan?)null;
                        vitesse += v;
                        var affiche = c.CheminLecteur(c.Tous || c.Multi ? n : $"{c.Bucket.Trim()}/{n}") ?? n;
                        transferts.Add(new[] { affiche, c.Lecteur, $"{pct} %", Debit(v), Versions.Taille(taille), eta is { } d ? Duree(d) : "" });
                    }
            }
            catch { /* rclone occupé : on garde l'affichage au prochain tour */ }
            totalEnvois += enCours + enAttente;
            vitesseTotale += vitesse;
            var etat = enCours + enAttente > 0 ? "Synchro en cours" : "À jour";
            var envois = enCours + enAttente == 0 ? "Aucun" : $"{enCours} en cours, {enAttente} en attente";
            lecteurs.Add(new[] { nom, etat, envois, Debit(vitesse), CacheTexte(c, utilise, fichiers), DisqueLibre(c),
                m.DernierIndex is { } di ? di.ToString("HH:mm:ss") : "en cours…" });

            if (i.Verrous != null)
                foreach (var v in i.Verrous.Autres)
                    verrous.Add(new[] { c.CheminLecteur(v.Fichier) ?? v.Fichier, v.PC, v.Utilisateur, v.Depuis.ToLocalTime().ToString("HH:mm"), c.Lecteur });
            if (i.Verrous != null)
                foreach (var f in i.Verrous.Miens)
                    verrous.Add(new[] { c.CheminLecteur(f) ?? f, Environment.MachineName + " (ce PC)", Environment.UserName, "", c.Lecteur });
        }
        Remplir(_lecteurs, lecteurs);
        Remplir(_transferts, transferts);
        if (!_cfg.VerrouEntrePc) verrous = new() { new[] { "Verrou entre PC désactivé (menu Options)", "", "", "", "" } };
        Remplir(_verrous, verrous);
        if (IsDisposed || Disposing) return;
        _resume.Text = montes == 0 ? "Aucun lecteur connecté"
            : totalEnvois == 0 ? "Tout est synchronisé"
            : $"{totalEnvois} fichier(s) à envoyer · {Debit(vitesseTotale)}";
        _resume.ForeColor = totalEnvois == 0 && montes > 0 ? Color.FromArgb(16, 130, 60) : SystemColors.ControlText;
    }

    private static string Duree(TimeSpan d) => d.TotalHours >= 1 ? $"{(int)d.TotalHours} h {d.Minutes:00}" : d.TotalMinutes >= 1 ? $"{(int)d.TotalMinutes} min" : $"{d.Seconds} s";

    private static string CacheTexte(Connexion c, long? utilise, int? fichiers)
    {
        var max = $"{c.CacheMaxGo} Go";
        if (utilise == null) return $"max. {max}";
        return $"{Versions.Taille(utilise.Value)} / {max}" + (fichiers is { } f ? $" ({f} fich.)" : "");
    }

    private static string DisqueLibre(Connexion c)
    {
        try
        {
            var racine = Path.GetPathRoot(c.CheminCache);
            if (string.IsNullOrEmpty(racine)) return "";
            var d = new DriveInfo(racine);
            return $"{racine.TrimEnd('\\')} : {Versions.Taille(d.AvailableFreeSpace)} libres";
        }
        catch { return ""; }
    }

    private bool _chargementPc;

    private async Task ChargerPcAsync()
    {
        if (IsDisposed || _chargementPc) return;
        _chargementPc = true;
        if (_pc.Items.Count == 0) _etatPc.Text = "Lecture…";
        var appareils = new List<(int Rang, string[] Ligne)>();
        var messages = new List<string>();
        try
        {
            foreach (var c in _cfg.Connexions.OrderBy(c => c.Lettre).ToList())
            {
                try
                {
                    var (pcs, erreur) = await Presence.LireAsync(c);
                    foreach (var p in pcs)
                    {
                        var ici = string.Equals(p.PC, Environment.MachineName, StringComparison.OrdinalIgnoreCase);
                        var (rang, etat) = ici ? (0, "En ligne") : EtatAppareil.De(p.Version.EndsWith("Android", StringComparison.Ordinal), p.Vu.ToLocalTime(), DateTime.Now);
                        appareils.Add((rang, new[] { p.PC + (ici ? " (ce PC)" : ""), $"{c.NomAffiche} ({c.Lecteur})", p.Version, p.Cle, etat, p.Vu.ToLocalTime().ToString("dd/MM/yyyy HH:mm") }));
                    }
                    if (Presence.DerniereErreur(c) is { } envoi) messages.Add($"{c.Lecteur} ce PC n'a pas pu se signaler ({envoi}).");
                    else if (erreur != null) messages.Add($"{c.Lecteur} liste illisible ({erreur}).");
                }
                catch (Exception e) { messages.Add($"{c.Lecteur} {e.Message}"); }
            }
            appareils = appareils.OrderBy(a => a.Rang).ToList();   // les appareils éteints en bas, sinon l'ordre des lecteurs
            // Par lecteur : deux clouds différents ont forcément deux clés différentes.
            var plusieursCles = appareils.Select(a => a.Ligne).Where(l => l[3] != "?").GroupBy(l => l[1]).Where(g => g.Select(l => l[3]).Distinct().Count() > 1).Select(g => g.Key).ToList();
            var noms = appareils.Select(a => a.Ligne[0]).Distinct(StringComparer.OrdinalIgnoreCase).Count();
            if (messages.Count == 0)
                messages.Add(noms == 0 ? "Aucun PC trouvé (la liste se remplit toutes les 5 minutes)."
                    : noms == 1 ? "Un seul PC trouvé. Les autres doivent avoir Cirrova 0.4.3 ou plus."
                    : plusieursCles.Count == 0 ? $"{noms} PC, avec la même clé pour chaque lecteur."
                    : $"{noms} PC, clés différentes sur {string.Join(", ", plusieursCles)}.");
        }
        finally { _chargementPc = false; }
        if (IsDisposed || Disposing) return;
        _etatPc.Text = string.Join("  ", messages);
        Remplir(_pc, appareils.Select(a => a.Ligne).ToList(), i => appareils[i].Rang == 2);
    }
}
