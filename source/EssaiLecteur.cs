#if TEST_MAJ
using System.Reflection;

namespace Cirrova;

/// <summary>
/// Copie d'essai seulement (tests/windows/Tester-Services.ps1) : remplit la vraie fenêtre d'ajout d'un lecteur, teste,
/// enregistre, monte le lecteur dans Windows et s'en sert. Arguments : rapport, puis « service;serveur;port;utilisateur;
/// mot de passe;dossier de départ » pour chaque service.
/// </summary>
internal static class EssaiLecteur
{
    private static T Champ<T>(object o, string nom) => (T)o.GetType().GetField(nom, BindingFlags.NonPublic | BindingFlags.Instance)!.GetValue(o)!;

    private static async Task<bool> Attendre(Func<bool> condition, int secondes = 40)
    {
        for (var i = 0; i < secondes * 5; i++) { if (condition()) return true; await Task.Delay(200); }
        return condition();
    }

    private static Button Bouton(Control c, string texte) =>
        c.Controls.Cast<Control>().Select(x => x is Button b && b.Text == texte ? b : Bouton(x, texte)).FirstOrDefault(b => b != null)!;

    public static void Lancer(string rapport, string[] services)
    {
        var lignes = new List<string>();
        void Verifie(string nom, bool ok, string? detail = null) => lignes.Add((ok ? "ok      " : "ÉCHEC   ") + nom + (ok || detail == null ? "" : $" : {detail}"));
        var hote = new Form { ShowInTaskbar = false, WindowState = FormWindowState.Minimized };
        hote.Shown += async (_, _) =>
        {
            try
            {
                // Chaque service montre ses propres champs, sans erreur.
                using (var f = new ConnexionForm(new Connexion(), Array.Empty<Connexion>(), nouveau: true))
                {
                    f.Show();
                    var liste = Champ<ComboBox>(f, "_fournisseur");
                    Verifie("tous les services proposés", liste.Items.Count == Enum.GetValues<Fournisseur>().Length);
                    for (var i = 0; i < liste.Items.Count; i++)
                    {
                        liste.SelectedIndex = i;
                        var visibles = new[] { "_region", "_endpoint", "_port", "_typeDav", "_securite", "_bucket", "_cleAcces", "_cleSecrete", "_fichierCle", "_connecter", "_racine" }
                            .Where(n => Champ<Control>(f, n).Visible).Select(n => n[1..]);
                        lignes.Add($"CHAMPS {liste.Text} : {string.Join(" ", visibles)} : « {Champ<TextBox>(f, "_nom").Text} »");
                    }
                    f.Close();
                }
                EssaiLettres(Verifie);
                foreach (var s in services) await ServiceAsync(s.Split(';'), Verifie);
            }
            catch (Exception e) { Verifie("essai", false, e.ToString()); }
            File.WriteAllLines(rapport, lignes);
            hote.Close();
        };
        Application.Run(hote);
    }

    /// <summary>Les lettres prises dans Windows ne sont pas proposées : disques, lecteur virtuel, lecteur réseau déconnecté.</summary>
    private static void EssaiLettres(Action<string, bool, string?> verifie)
    {
        static void Subst(string arguments) =>
            System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo("subst", arguments) { CreateNoWindow = true })!.WaitForExit();
        static List<string> Proposees(ConnexionForm f) => Champ<ComboBox>(f, "_lettre").Items.Cast<string>().ToList();
        const string memorise = @"Network\R";
        Subst($"S: \"{Path.GetTempPath().TrimEnd('\\')}\"");
        Microsoft.Win32.Registry.CurrentUser.CreateSubKey(memorise).Dispose();
        try
        {
            var demonte = new Connexion { Lettre = "T", NomAffiche = "Démonté" };
            using (var f = new ConnexionForm(new Connexion { Lettre = "S" }, new[] { demonte }, nouveau: true))
            {
                f.Show();
                var l = Proposees(f);
                var windows = Environment.GetLogicalDrives().Select(d => d[..1]).ToList();
                verifie("lettres : S: bien prise pour l'essai", windows.Contains("S"), string.Join(" ", windows));
                verifie("lettres : aucune lettre de Windows proposée", !l.Intersect(windows).Any(), string.Join(" ", l));
                verifie("lettres : lecteur réseau déconnecté non proposé", !l.Contains("R"), string.Join(" ", l));
                verifie("lettres : lecteur Cirrova démonté non proposé", !l.Contains("T"), string.Join(" ", l));
                verifie("lettres : première libre choisie", Champ<ComboBox>(f, "_lettre").Text == "U", Champ<ComboBox>(f, "_lettre").Text);
                Subst("S: /D");
                Champ<ComboBox>(f, "_lettre").DroppedDown = true;
                verifie("lettres : S: libérée, proposée à l'ouverture de la liste", Proposees(f).Contains("S"), string.Join(" ", Proposees(f)));
                verifie("lettres : choix gardé à l'ouverture de la liste", Champ<ComboBox>(f, "_lettre").Text == "U", Champ<ComboBox>(f, "_lettre").Text);
                f.Close();
            }
            Subst($"S: \"{Path.GetTempPath().TrimEnd('\\')}\"");
            using (var f = new ConnexionForm(new Connexion { Lettre = "S" }, new[] { demonte }, nouveau: false))
            {
                f.Show();
                verifie("lettres : lecteur modifié, sa lettre reste choisie", Champ<ComboBox>(f, "_lettre").Text == "S", Champ<ComboBox>(f, "_lettre").Text);
                f.Close();
            }
            // Lettre prise au moment du montage : rien n'est lancé, l'autre lecteur reste en place.
            var bloque = new Connexion { Lettre = "S", NomAffiche = "Bloqué" };
            using (var m = new Montage())
            {
                string? occupant = null;
                try { m.Monter(bloque); } catch (LettrePriseException e) { occupant = e.Occupant; }
                verifie("lettres : montage interrompu si la lettre est prise", occupant != null && !m.Monte && Directory.Exists("S:\\"), occupant);
                verifie("lettres : l'occupant est décrit", occupant?.Contains("disque") == true, occupant);
            }
            verifie("lettres : lettre libre, rien ne bloque", Lettres.Occupant("U") == null, Lettres.Occupant("U"));
            verifie("lettres : lecteur réseau déconnecté, le montage reste possible", Lettres.Occupant("R") == null, Lettres.Occupant("R"));
            using (var f = new LettrePriseForm(bloque, "un disque", new[] { "T" }))
            {
                f.Show();
                verifie("lettres : une autre lettre libre est proposée", f.Lettre == "U", f.Lettre);
                Bouton(f, "Utiliser cette lettre").PerformClick();
                verifie("lettres : autre lettre acceptée", f.DialogResult == DialogResult.OK, f.DialogResult.ToString());
                f.DialogResult = DialogResult.None;
                Bouton(f, "Réessayer sur S:").PerformClick();
                verifie("lettres : réessayer", f.DialogResult == DialogResult.Retry, f.DialogResult.ToString());
                f.Close();
            }
        }
        finally
        {
            Subst("S: /D");
            Microsoft.Win32.Registry.CurrentUser.DeleteSubKey(memorise, false);
        }
    }

    private static async Task ServiceAsync(string[] s, Action<string, bool, string?> verifie)
    {
        var service = Enum.Parse<Fournisseur>(s[0]);
        void V(string nom, bool ok, string? detail = null) => verifie($"{s[0]} : {nom}", ok, detail);
        Connexion c;
        using (var f = new ConnexionForm(new Connexion { Lettre = "U" }, Array.Empty<Connexion>(), nouveau: true))
        {
            f.Show();
            Champ<ComboBox>(f, "_fournisseur").Text = Connexion.NomFournisseur(service);
            Champ<TextBox>(f, "_endpoint").Text = s[1];
            Champ<TextBox>(f, "_port").Text = s[2];
            Champ<TextBox>(f, "_cleAcces").Text = s[3];
            Champ<TextBox>(f, "_racine").Text = s[5];
            if (service == Fournisseur.Ftp) Champ<ComboBox>(f, "_securite").SelectedIndex = 2;
            if (service == Fournisseur.WebDav) Champ<ComboBox>(f, "_typeDav").SelectedIndex = 2;
            var etat = Champ<Label>(f, "_etat");
            var tester = Bouton(f, "Tester la connexion");
            async Task<string> Tester() { tester.PerformClick(); await Attendre(() => tester.Enabled, 70); return etat.Text; }
            Champ<TextBox>(f, "_cleSecrete").Text = "faux";
            var refus = await Tester();
            V("mauvais mot de passe refusé", refus == "Échec : identifiant ou mot de passe refusé.", refus);
            Champ<TextBox>(f, "_cleSecrete").Text = s[4];
            var succes = await Tester();
            V("connexion testée", succes.StartsWith("Connexion réussie", StringComparison.Ordinal), succes);
            var ok = Bouton(f, "Enregistrer");
            ok.PerformClick();
            await Attendre(() => f.DialogResult == DialogResult.OK || ok.Enabled, 70);
            V("lecteur enregistré", f.DialogResult == DialogResult.OK, etat.Text);
            if (f.DialogResult != DialogResult.OK) return;
            c = f.Resultat;
        }
        V("rien de provisoire ne reste", File.Exists(c.FichierCompte) && Directory.GetFiles(Path.GetDirectoryName(c.FichierCompte)!, "*.provisoire").Length == 0);
        V("mot de passe absent de config.json", !System.Text.Json.JsonSerializer.Serialize(c).Contains(s[4]));

        using var m = new Montage();
        var arret = "";
        m.Arrete += x => arret = x;
        await Task.Run(() => m.Monter(c));
        V("lecteur monté", await Attendre(() => Directory.Exists(c.Lecteur + "\\")), arret);
        V("index prêt", await Attendre(() => m.DernierIndex != null));
        var dossier = c.Lecteur + "\\Été";
        await Task.Run(() =>
        {
            Directory.CreateDirectory(dossier);
            File.WriteAllText(dossier + "\\note.tmp", "bonjour");
            File.Move(dossier + "\\note.tmp", dossier + "\\note.txt");
        });
        V("fichier relu", await Task.Run(() => File.ReadAllText(dossier + "\\note.txt")) == "bonjour");
        async Task<string> Cloud() => (await Rclone.ExecuterAvecSortieAsync(c, "cat", c.Chemin + "/Été/note.txt")).Sortie;
        var recu = "";
        for (var i = 0; i < 30 && recu != "bonjour"; i++) { await Task.Delay(1000); recu = await Cloud(); }
        V("fichier arrivé sur le serveur", recu == "bonjour", recu);
        // Un autre appareil ajoute un fichier : visible après « Forcer la synchro ».
        var autre = Path.GetTempFileName();
        await Rclone.ExecuterAsync(c, "copyto", autre, c.Chemin + "/Été/autre.txt");
        await m.ForcerSynchroAsync();
        V("fichier d'un autre appareil visible", await Attendre(() => File.Exists(dossier + "\\autre.txt")));
        V("dossier interne masqué", await Presence.PublierAsync(c).ContinueWith(t => !t.IsFaulted) && Presence.DerniereErreur(c) == null
            && !Directory.Exists(c.Lecteur + "\\" + Montage.DossierInterne), Presence.DerniereErreur(c));
        await Task.Run(() => Directory.Delete(dossier, true));
        V("dossier supprimé", !Directory.Exists(dossier));
        await m.DemonterAsync();
        V("lettre libérée après le démontage", Lettres.Occupant(c.Lecteur[..1]) == null, Lettres.Occupant(c.Lecteur[..1]));
        V("dossier supprimé sur le serveur", !(await Rclone.ExecuterAvecSortieAsync(c, "lsf", c.Chemin)).Sortie.Contains("Été"));
        Comptes.Supprimer(c);
        Identifiants.Supprimer(c.Cible);
    }
}
#endif
