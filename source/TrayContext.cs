using System.Drawing.Drawing2D;

namespace Cirrova;

/// <summary>Icône dans la barre des tâches : un sous-menu par lecteur, historique, gestion des lecteurs.</summary>
public sealed class TrayContext : ApplicationContext
{
    private readonly NotifyIcon _icone;
    private readonly ContextMenuStrip _menu = new();
    private readonly Dictionary<string, Montage> _montages = new();
    private readonly System.Windows.Forms.Timer _minuteurEtat = new() { Interval = 5000 };
    private readonly System.Windows.Forms.Timer _minuteurJournal = new() { Interval = 5 * 60 * 1000 };
    private readonly SynchronizationContext _ui;
    private Config _cfg;
    private bool _quitter;
    private readonly ArretWindows _arret = new();
    private readonly Dictionary<string, SuiviCache> _suivis = new();
    private readonly Dictionary<string, GestionVerrous> _verrous = new();
    private readonly System.Windows.Forms.Timer _minuteurSuivi = new() { Interval = 3000 };
    private readonly System.Windows.Forms.Timer _minuteurMaj = new() { Interval = 5 * 60 * 1000 };
    private EtatForm? _fenetreEtat;
    private bool _majEnCours;
    private DateTime _derniereRecherche = DateTime.MinValue;
    private DateTime _majReporteeJusqua = DateTime.MinValue;
    private readonly EventWaitHandle _demandeQuitter = new(false, EventResetMode.AutoReset, Installation.EvenementQuitter);
    private readonly RegisteredWaitHandle _attenteQuitter;
    private readonly EventWaitHandle _dejaLance = new(false, EventResetMode.AutoReset, Installation.EvenementDejaLance);
    private readonly RegisteredWaitHandle _attenteDejaLance;

    public TrayContext()
    {
        _ui = SynchronizationContext.Current ?? new WindowsFormsSynchronizationContext();
        _cfg = Config.Charger();
        Demarrage.Appliquer(_cfg.LancerAvecWindows);
        MenuExplorateur.Appliquer(_cfg);

        _menu.Opening += (_, _) => ConstruireMenu();
        ConstruireMenu();
        _icone = new NotifyIcon { Icon = CreerIcone(), ContextMenuStrip = _menu, Visible = true, Text = "Cirrova" };
        _icone.DoubleClick += (_, _) =>
        {
            var premier = _cfg.Connexions.OrderBy(c => c.Lettre).FirstOrDefault();
            if (premier != null) OuvrirLecteur(premier); else GererLecteurs();
        };

        _arret.ArretEnCours += () =>
        {
            // Windows s'arrête : on coupe les lecteurs vite et proprement. Les fichiers pas encore
            // envoyés restent dans le cache et repartent au prochain démarrage.
            _quitter = true;
            foreach (var m in _montages.Values.Where(m => m.Monte).ToList())
                try { Task.Run(() => m.DemonterAsync()).Wait(4000); } catch { }
        };
        _arret.Show();

        _minuteurEtat.Tick += async (_, _) => await MajInfobulleAsync();
        _minuteurEtat.Start();
        _minuteurJournal.Tick += async (_, _) => await PublierJournauxAsync();
        _minuteurJournal.Start();
        _minuteurSuivi.Tick += async (_, _) => await SuiviAsync();
        _minuteurSuivi.Start();
        _minuteurMaj.Tick += async (_, _) => await VerifierMajAsync(manuel: false);
        _minuteurMaj.Start();
        // Première recherche de mise à jour 2 minutes après le démarrage (laisse le temps de monter les lecteurs).
        var premiereMaj = new System.Windows.Forms.Timer { Interval = 2 * 60 * 1000 };
        premiereMaj.Tick += async (_, _) => { premiereMaj.Dispose(); await VerifierMajAsync(manuel: false); };
        premiereMaj.Start();

        // L'installateur demande la fermeture de l'appli avant de remplacer ses fichiers.
        _attenteQuitter = ThreadPool.RegisterWaitForSingleObject(_demandeQuitter,
            (_, _) => _ui.Post(async _ => { if (!_quitter) await QuitterAsync(); }, null), null, Timeout.Infinite, executeOnlyOnce: false);
        _attenteDejaLance = ThreadPool.RegisterWaitForSingleObject(_dejaLance,
            (_, _) => _ui.Post(_ => { if (!_quitter) Bulle("Cirrova est déjà ouvert : son icône est près de l'horloge.", ToolTipIcon.Info); }, null),
            null, Timeout.Infinite, executeOnlyOnce: false);

        if (_cfg.DerniereVersion != Presence.VersionAppli)
        {
            if (_cfg.DerniereVersion != "") Bulle($"Cirrova est maintenant en version {Presence.VersionAppli}.", ToolTipIcon.Info);
            MiseAJour.NettoyerTelechargements();
            _cfg.DerniereVersion = Presence.VersionAppli;
            _cfg.Enregistrer();
        }
        _ui.Post(_ => Demarrer(), null);
    }

    private bool EstMonte(string id) => _montages.TryGetValue(id, out var m) && m.Monte;

    private void Demarrer()
    {
        if (_cfg.Connexions.Count == 0)
        {
            Bulle("Bienvenue ! Ajoute ton premier lecteur réseau.", ToolTipIcon.Info);
            GererLecteurs();
            if (_cfg.Connexions.Count == 0) return;
        }
        if (!Prerequis.WinFspInstalle() || Prerequis.CheminRclone() == null)
        {
            var r = MessageBox.Show("WinFsp et rclone sont nécessaires pour créer les lecteurs réseau.\n\nLes installer maintenant ? (winget, sinon téléchargement direct depuis les sources officielles)",
                "Cirrova", MessageBoxButtons.YesNo, MessageBoxIcon.Question);
            if (r == DialogResult.Yes) _ = InstallerPrerequisAsync(monterEnsuite: true);
            return;
        }
        MonterAuDemarrage();
        if (RcloneCorrige.Probleme is { } p)
            Bulle($"Protection contre les fichiers vides incomplète : le rclone corrigé n'est pas utilisé ({p}).", ToolTipIcon.Warning);
    }

    private void MonterAuDemarrage()
    {
        var montes = new List<string>();
        var erreurs = new List<string>();
        var reprise = 0;
        foreach (var c in _cfg.Connexions.OrderBy(c => c.Lettre))
        {
            // Un lecteur qui a encore des fichiers à envoyer (PC éteint pendant la synchro) est
            // toujours monté, pour que l'envoi reprenne tout seul.
            var attente = Montage.FichiersEnAttente(c.CheminCache);
            if (!c.MonterAuDemarrage && attente == 0) continue;
            if (Monter(c, silencieux: true, erreurs)) { montes.Add($"{c.NomAffiche} ({c.Lecteur})"); reprise += attente; }
        }
        // Une seule bulle : la suivante remplacerait l'avertissement. Pas de fenêtre au démarrage de Windows.
        if (erreurs.Count > 0)
            Bulle(string.Join("\n", erreurs) + "\nPour réessayer : icône de Cirrova, puis « Monter ».", ToolTipIcon.Warning);
        else if (montes.Count > 0)
            Bulle("Disponible dans Ce PC : " + string.Join(", ", montes) +
                  (reprise > 0 ? $"\nReprise de l'envoi de {reprise} fichier(s) laissé(s) en attente." : ""), ToolTipIcon.Info);
    }

    private void ConstruireMenu()
    {
        _menu.Items.Clear();
        foreach (var c in _cfg.Connexions.OrderBy(c => c.Lettre))
        {
            var cnx = c;
            var monte = EstMonte(c.Id);
            var sous = new ToolStripMenuItem($"{c.NomAffiche} ({c.Lecteur})" + (monte ? "" : " : déconnecté"));
            if (monte) sous.Font = new Font(SystemFonts.MenuFont!, FontStyle.Bold);
            sous.DropDownItems.Add(new ToolStripMenuItem("Ouvrir", null, (_, _) => OuvrirLecteur(cnx)));
            sous.DropDownItems.Add(new ToolStripSeparator());
            sous.DropDownItems.Add(new ToolStripMenuItem("Monter", null, (_, _) => Monter(cnx, silencieux: false)) { Enabled = !monte });
            sous.DropDownItems.Add(new ToolStripMenuItem("Démonter", null, async (_, _) => await DemonterAsync(cnx)) { Enabled = monte });
            sous.DropDownItems.Add(new ToolStripMenuItem("Forcer la synchro", null, async (_, _) => await ForcerSynchroAsync(cnx)) { Enabled = monte });
            sous.DropDownItems.Add(new ToolStripMenuItem("Anciennes versions d'un fichier…", null, (_, _) => AnciennesVersions(cnx))
                { Enabled = monte && c.VersionsDisponibles, ToolTipText = c.VersionsDisponibles ? "" : Connexion.SansVersions });
            sous.DropDownItems.Add(new ToolStripMenuItem("Corbeille cloud…", null, (_, _) => OuvrirCorbeille(cnx))
                { Enabled = c.VersionsDisponibles, ToolTipText = c.VersionsDisponibles ? "" : Connexion.SansVersions });
            if (monte && _montages.TryGetValue(c.Id, out var mi))
                sous.DropDownItems.Add(new ToolStripMenuItem(mi.DernierIndex is { } d
                    ? $"Index des dossiers à jour ({d:HH:mm:ss})" : "Index des dossiers en construction…") { Enabled = false });
            _menu.Items.Add(sous);
        }
        if (_cfg.Connexions.Count > 1)
        {
            _menu.Items.Add(new ToolStripSeparator());
            _menu.Items.Add(new ToolStripMenuItem("Tout monter", null, (_, _) =>
            {
                // Ceux dont la lettre est prise en dernier : leur fenêtre ne retarde pas les autres.
                foreach (var c in _cfg.Connexions.Where(c => !EstMonte(c.Id)).OrderBy(c => Lettres.Occupant(c.Lecteur[..1]) != null).ToList())
                    Monter(c, silencieux: false);
            }));
            _menu.Items.Add(new ToolStripMenuItem("Tout démonter", null, async (_, _) =>
            {
                foreach (var c in _cfg.Connexions.Where(c => EstMonte(c.Id)).ToList()) await DemonterAsync(c);
            }));
        }
        _menu.Items.Add(new ToolStripSeparator());
        _menu.Items.Add(new ToolStripMenuItem("État de la synchro…", null, (_, _) => OuvrirEtat()) { Font = new Font(SystemFonts.MenuFont!, FontStyle.Regular) });
        _menu.Items.Add(new ToolStripMenuItem("Historique de synchro", null, (_, _) => new HistoriqueForm(_cfg).Show()));
        _menu.Items.Add(new ToolStripMenuItem("Corbeille cloud…", null, (_, _) => OuvrirCorbeille(null)));
        _menu.Items.Add(new ToolStripMenuItem("Gérer les lecteurs…", null, (_, _) => GererLecteurs()));
        _menu.Items.Add(MenuOptions());
        _menu.Items.Add(new ToolStripMenuItem("À propos…", null, (_, _) => APropos()));
        if (!Prerequis.WinFspInstalle() || Prerequis.CheminRclone() == null)
            _menu.Items.Add(new ToolStripMenuItem("Installer les prérequis (WinFsp, rclone)", null, async (_, _) => await InstallerPrerequisAsync()));
        _menu.Items.Add(new ToolStripSeparator());
        _menu.Items.Add(new ToolStripMenuItem("Quitter", null, async (_, _) => await QuitterAsync()));
    }

    private void GererLecteurs()
    {
        using var f = new LecteursForm(_cfg, EstMonte);
        f.ShowDialog();
        if (f.Modifie) { _cfg = Config.Charger(); MenuExplorateur.Appliquer(_cfg); }
        // Oublie les montages des lecteurs supprimés (déjà démontés).
        foreach (var id in _montages.Keys.Where(id => _cfg.Connexions.All(c => c.Id != id)).ToList())
        {
            _montages[id].Dispose();
            _montages.Remove(id);
        }
    }

    /// <summary>La lettre est prise : une autre lettre, un nouvel essai, ou rien. L'autre lecteur n'est jamais touché.</summary>
    private bool LettrePrise(Connexion c, string occupant)
    {
        using var f = new LettrePriseForm(c, occupant, _cfg.Connexions.Where(x => x.Id != c.Id).Select(x => x.Lecteur[..1]));
        var reponse = f.ShowDialog();
        if (_quitter || reponse == DialogResult.Cancel) return false;
        if (reponse == DialogResult.OK && f.Lettre is { } lettre)
        {
            c.Lettre = lettre;
            // Les réglages ont pu être relus depuis l'ouverture du menu.
            if (_cfg.Connexions.Find(x => x.Id == c.Id) is not { } enregistre) return false;
            enregistre.Lettre = lettre;
            _cfg.Enregistrer();
            MenuExplorateur.Appliquer(_cfg);
        }
        return EstMonte(c.Id) || Monter(c, silencieux: false);
    }

    /// <summary>Monte un lecteur. Les erreurs vont dans la liste si elle est donnée, sinon dans une bulle.</summary>
    private bool Monter(Connexion c, bool silencieux, List<string>? erreurs = null)
    {
        if (!_montages.TryGetValue(c.Id, out var m))
        {
            m = new Montage();
            m.Arrete += msg => _ui.Post(_ =>
            {
                MajInfobulle();
                if (!string.IsNullOrEmpty(msg) && !_quitter) Bulle(msg, ToolTipIcon.Error);
            }, null);
            _montages[c.Id] = m;
        }
        try
        {
            m.Monter(c);
            var suivi = new SuiviCache(c);
            _suivis[c.Id] = suivi;
            var gv = new GestionVerrous(c, suivi);
            gv.Alerte += msg => _ui.Post(_ => Bulle(msg, ToolTipIcon.Warning), null);
            _verrous[c.Id] = gv;
            _ = RecupererAsync(c);
            _ = PublierJournalAsync(c);   // visible des autres PC tout de suite, sans attendre 5 minutes
            if (!silencieux) Bulle($"« {c.NomAffiche} ({c.Lecteur}) » est disponible dans Ce PC.", ToolTipIcon.Info);
            return true;
        }
        catch (LettrePriseException ex) when (!silencieux) { return LettrePrise(c, ex.Occupant); }
        catch (Exception ex)
        {
            if (erreurs != null) erreurs.Add(ex.Message);
            else Bulle(ex.Message, silencieux ? ToolTipIcon.Warning : ToolTipIcon.Error);
            return false;
        }
        finally { MajInfobulle(); }
    }

    private async Task DemonterAsync(Connexion c)
    {
        if (!_montages.TryGetValue(c.Id, out var m)) return;
        if (_verrous.Remove(c.Id, out var gv)) await gv.ToutRetirerAsync();
        _suivis.Remove(c.Id);
        await m.DemonterAsync();
        await PublierJournalAsync(c);
        MajInfobulle();
    }

    private async Task ForcerSynchroAsync(Connexion c)
    {
        if (!_montages.TryGetValue(c.Id, out var m)) return;
        try
        {
            await m.ForcerSynchroAsync();
            Bulle($"{c.NomAffiche} : liste des fichiers actualisée.", ToolTipIcon.Info);
        }
        catch (Exception ex) { Bulle($"{c.NomAffiche} : synchro impossible ({ex.Message}).", ToolTipIcon.Error); }
    }

    private async Task InstallerPrerequisAsync(bool monterEnsuite = false)
    {
        Bulle("Installation de WinFsp et rclone… Windows peut demander une autorisation.", ToolTipIcon.Info);
        var err = await Prerequis.InstallerAsync(!Prerequis.WinFspInstalle(), Prerequis.CheminRclone() == null,
            etape => Bulle(etape, ToolTipIcon.Info));
        if (err != null)
        {
            MessageBox.Show("Installation des prérequis impossible.\n\n" + err, "Cirrova", MessageBoxButtons.OK, MessageBoxIcon.Error);
            return;
        }
        Bulle("Prérequis installés.", ToolTipIcon.Info);
        if (monterEnsuite) MonterAuDemarrage();
    }

    private async Task PublierJournauxAsync()
    {
        foreach (var c in _cfg.Connexions.ToList()) await PublierJournalAsync(c);
        foreach (var c in _cfg.Connexions.Where(c => EstMonte(c.Id)).ToList()) await RecupererAsync(c);
    }

    private readonly HashSet<string> _echecsAnnonces = new(StringComparer.Ordinal);

    /// <summary>Envoie les fichiers oubliés dans un ancien dossier du cache (réessayé toutes les 5 minutes).</summary>
    private async Task RecupererAsync(Connexion c)
    {
        try
        {
            var (envoyes, echecs) = await Task.Run(() => Recuperation.TourAsync(c));
            if (envoyes.Count > 0)
                Bulle($"{c.NomAffiche} : {envoyes.Count} fichier(s) resté(s) dans l'ancien cache envoyé(s) au cloud, dont « {envoyes[0][(envoyes[0].LastIndexOf('/') + 1)..]} ».", ToolTipIcon.Info);
            if (echecs.Count > 0 && _echecsAnnonces.Add(c.Id))
                Bulle($"{c.NomAffiche} : {echecs.Count} fichier(s) de l'ancien cache pas encore envoyé(s), dont « {echecs[0]} ». Ne vide pas le cache.", ToolTipIcon.Warning);
        }
        catch { /* réessayé au prochain passage */ }
    }

    private static async Task PublierJournalAsync(Connexion c)
    {
        if (Prerequis.CheminRclone() == null || Identifiants.Lire(c.Cible) == null) return;
        // La fiche d'abord : elle est minuscule, et l'historique peut prendre du temps.
        try { await Presence.PublierAsync(c); } catch { /* réessayé au prochain passage */ }
        try { await Journal.PublierAsync(c); } catch { }
    }

    /// <summary>Choisit un fichier du lecteur puis montre ses anciennes versions.</summary>
    private void AnciennesVersions(Connexion c)
    {
        using var d = new OpenFileDialog
        {
            InitialDirectory = c.Lecteur + "\\",
            Title = $"Anciennes versions : choisis un fichier de {c.NomAffiche}",
            Filter = "Tous les fichiers|*.*"
        };
        if (d.ShowDialog() != DialogResult.OK) return;
        VersionsForm.Pour(_cfg, d.FileName)?.Show();
    }

    private void OuvrirLecteur(Connexion c)
    {
        if (!EstMonte(c.Id) && !Monter(c, silencieux: false)) return;
        System.Diagnostics.Process.Start("explorer.exe", c.Lecteur + "\\");
    }

    private void MajInfobulle()
    {
        var n = _cfg.Connexions.Count(c => EstMonte(c.Id));
        _icone.Text = Tronquer($"Cirrova : {n} lecteur(s) connecté(s) sur {_cfg.Connexions.Count}");
    }

    private async Task MajInfobulleAsync()
    {
        int enCours = 0, enAttente = 0, n = 0;
        foreach (var m in _montages.Values.Where(m => m.Monte).ToList())
        {
            n++;
            if (await m.EnvoisAsync() is { } v) { enCours += v.EnCours; enAttente += v.EnAttente; }
        }
        _arret.MajEnvois(enCours + enAttente);
        var texte = $"Cirrova : {n} lecteur(s) connecté(s) sur {_cfg.Connexions.Count}";
        if (n > 0)
            texte += enCours + enAttente > 0 ? $"\n{enCours} envoi(s) en cours, {enAttente} en attente" : "\nTout est synchronisé";
        _icone.Text = Tronquer(texte);
    }

    private static string Tronquer(string s) => s.Length <= 127 ? s : s[..127];

    private void Bulle(string msg, ToolTipIcon type) => _icone.ShowBalloonTip(5000, "Cirrova", msg, type);

    private async Task QuitterAsync()
    {
        _quitter = true;
        var restants = 0;
        foreach (var m in _montages.Values.Where(m => m.Monte).ToList())
            if (await m.EnvoisAsync() is { } v) restants += v.EnCours + v.EnAttente;
        if (restants > 0 &&
            MessageBox.Show($"{restants} fichier(s) ne sont pas encore envoyés.\nIls partiront au prochain lancement.\n\nQuitter quand même ?",
                "Cirrova", MessageBoxButtons.YesNo, MessageBoxIcon.Warning) != DialogResult.Yes)
        {
            _quitter = false;
            return;
        }
        foreach (var c in _cfg.Connexions.Where(c => EstMonte(c.Id)).ToList()) await DemonterAsync(c);
        Fermer();
    }

    /// <summary>Fin de l'appli, une fois les lecteurs démontés.</summary>
    private void Fermer()
    {
        foreach (var t in new[] { _minuteurEtat, _minuteurJournal, _minuteurSuivi, _minuteurMaj }) t.Stop();
        EtatExplorateur.Effacer();
        _attenteQuitter.Unregister(null);
        _attenteDejaLance.Unregister(null);
        foreach (var m in _montages.Values) m.Dispose();
        _icone.Visible = false;
        _icone.Dispose();
        _arret.MajEnvois(0);
        _arret.Dispose();
        ExitThread();
    }

    // ---------- Suivi du cache, verrous et icônes de l'Explorateur ----------

    private int _suiviEnCours;

    private async Task SuiviAsync()
    {
        if (_quitter || Interlocked.Exchange(ref _suiviEnCours, 1) == 1) return;
        try
        {
            var actifs = _cfg.Connexions.Where(c => EstMonte(c.Id) && _suivis.ContainsKey(c.Id)).ToList();
            await Task.Run(() => { foreach (var c in actifs) _suivis[c.Id].Scanner(); });
            EtatExplorateur.Ecrire(actifs.Select(c => (c,
                (IEnumerable<string>)_suivis[c.Id].EnAttente,
                _verrous.TryGetValue(c.Id, out var v) ? v.Autres.Select(x => x.Fichier) : Enumerable.Empty<string>())).ToList());
            foreach (var c in actifs)
                if (_verrous.TryGetValue(c.Id, out var gv)) await gv.TourAsync(_cfg.VerrouEntrePc);
        }
        catch { }
        finally { Interlocked.Exchange(ref _suiviEnCours, 0); }
    }

    private List<InfosLecteur> Infos() => _cfg.Connexions.OrderBy(c => c.Lettre).Select(c => new InfosLecteur(c,
        _montages.GetValueOrDefault(c.Id), _suivis.GetValueOrDefault(c.Id), _verrous.GetValueOrDefault(c.Id))).ToList();

    private void OuvrirEtat()
    {
        if (_fenetreEtat is { IsDisposed: false }) { _fenetreEtat.Activate(); return; }
        _fenetreEtat = new EtatForm(_cfg, Infos, () => OuvrirCorbeille(null), () => new HistoriqueForm(_cfg).Show());
        _fenetreEtat.Show();
    }

    private void OuvrirCorbeille(Connexion? c)
    {
        if (_cfg.Connexions.Count == 0) return;
        if (!_cfg.Connexions.Any(x => x.VersionsDisponibles)) { Bulle(Connexion.SansVersions, ToolTipIcon.Info); return; }
        new CorbeilleForm(_cfg, EstMonte, c).Show();
    }

    private void APropos()
    {
        using var f = new AProposForm(_cfg, () => VerifierMajAsync(manuel: true));
        f.ShowDialog();
    }

    private ToolStripMenuItem MenuOptions()
    {
        var o = new ToolStripMenuItem("Options");
        o.DropDownItems.Add(new ToolStripMenuItem("Verrou entre PC (lecture seule si un fichier est utilisé ailleurs)", null, (_, _) =>
        {
            _cfg.VerrouEntrePc = !_cfg.VerrouEntrePc;
            _cfg.Enregistrer();
        }) { Checked = _cfg.VerrouEntrePc });
        o.DropDownItems.Add(new ToolStripMenuItem("Icônes d'état dans l'Explorateur", null, (_, _) => BasculerIcones())
            { Checked = EtatExplorateur.Activees() });
        o.DropDownItems.Add(new ToolStripSeparator());
        o.DropDownItems.Add(new ToolStripMenuItem("Mises à jour…", null, (_, _) => ReglerMaj()));
        o.DropDownItems.Add(new ToolStripMenuItem("Rechercher une mise à jour maintenant", null, async (_, _) => await VerifierMajAsync(manuel: true)));
        return o;
    }

    private void BasculerIcones()
    {
        var activer = !EtatExplorateur.Activees();
        if (activer && EtatExplorateur.NombreDeclarees() >= 12 &&
            MessageBox.Show($"Windows n'affiche que 15 sortes d'icônes d'état au total, et {EtatExplorateur.NombreDeclarees()} sont déjà déclarées " +
                            "(OneDrive, Mountain Duck, Dropbox…). Les icônes de Cirrova pourraient ne pas s'afficher.\n\nContinuer ?",
                "Icônes d'état", MessageBoxButtons.YesNo, MessageBoxIcon.Warning) != DialogResult.Yes) return;
        if (!EtatExplorateur.ChangerEnAdmin(activer))
        {
            Bulle("Icônes d'état : action annulée ou refusée par Windows.", ToolTipIcon.Warning);
            return;
        }
        if (MessageBox.Show((activer ? "Icônes d'état activées." : "Icônes d'état retirées.") +
                            "\n\nL'Explorateur doit redémarrer pour en tenir compte (la barre des tâches clignote une seconde, " +
                            "les fenêtres de dossiers ouvertes se ferment). Le faire maintenant ?",
                "Icônes d'état", MessageBoxButtons.YesNo, MessageBoxIcon.Question) == DialogResult.Yes)
            EtatExplorateur.RedemarrerExplorateur();
    }

    private void ReglerMaj()
    {
        using var f = new MisesAJourForm(_cfg.MisesAJour, () => VerifierMajAsync(manuel: true));
        if (f.ShowDialog() != DialogResult.OK) return;
        _cfg.MisesAJour = f.Resultat;
        _cfg.Enregistrer();
        _derniereRecherche = DateTime.MinValue;   // le nouveau réglage s'applique dès le prochain passage (5 min)
    }

    /// <summary>Fichiers pas encore envoyés, ou null si un lecteur ne répond pas (dans le doute, on attend).</summary>
    private async Task<int?> EnvoisRestantsAsync()
    {
        var n = 0;
        foreach (var m in _montages.Values.Where(m => m.Monte).ToList())
        {
            if (await m.EnvoisAsync() is not { } v) return null;
            n += v.EnCours + v.EnAttente;
        }
        return n;
    }

    /// <summary>
    /// Passage automatique : seulement si les mises à jour sont activées, dans une plage choisie et pas reportées.
    /// Recherche manuelle : à tout moment, avec une question avant d'installer.
    /// </summary>
    private async Task VerifierMajAsync(bool manuel)
    {
        if (_majEnCours || _quitter) return;
        var debut = DateTime.Now;
        if (!manuel && (!_cfg.MisesAJour.Autorise(debut) || debut < _majReporteeJusqua
                        || debut - _derniereRecherche < TimeSpan.FromMinutes(30))) return;
        _majEnCours = true;
        try
        {
            if (await MiseAJour.ChercherAsync() is not { } annonce)
            {
                _derniereRecherche = debut;
                if (manuel) Bulle($"Tu as déjà la dernière version ({Presence.VersionAppli}).", ToolTipIcon.Info);
                return;
            }
            // Une installation qui échoue ne doit pas couper les lecteurs toutes les 30 minutes.
            if (!manuel && _cfg.MajTentee == annonce.Version && (DateTime.Now - _cfg.MajTenteeLe).Duration() < TimeSpan.FromDays(1))
            {
                _derniereRecherche = debut;
                return;
            }
            if (manuel) Bulle($"Téléchargement de Cirrova {annonce.Version}…", ToolTipIcon.Info);
            var installateur = await MiseAJour.TelechargerAsync(annonce);

            var envois = await EnvoisRestantsAsync();
            if (manuel)
            {
                if (MessageBox.Show(
                        $"Cirrova {annonce.Version} est prêt à être installé (tu as la version {Presence.VersionAppli}).\n\n" +
                        (envois != 0 ? "Des fichiers sont peut-être encore en cours d'envoi ; ils repartiront après la mise à jour.\n\n" : "") +
                        "L'installer maintenant ? Tes lecteurs sont coupés quelques secondes, puis l'appli redémarre.",
                        "Mise à jour disponible", MessageBoxButtons.YesNo, MessageBoxIcon.Question) != DialogResult.Yes) return;
            }
            else
            {
                // Envois en cours ou fichiers utilisés récemment : nouvel essai au prochain passage, dans 5 minutes.
                if (envois != 0 || _suivis.Values.Any(x => x.EnUtilisation.Count > 0)) return;
                using (var f = new CompteAReboursForm(annonce.Version))
                    if (f.ShowDialog() != DialogResult.OK) { _majReporteeJusqua = DateTime.Now.AddHours(4); return; }
                // La situation a pu changer pendant le compte à rebours.
                if (_quitter || !_cfg.MisesAJour.Autorise(DateTime.Now) || await EnvoisRestantsAsync() != 0) return;
            }
            if (_quitter) return;

            _quitter = true;
            var aRemonter = _cfg.Connexions.Where(c => EstMonte(c.Id)).ToList();
            foreach (var c in aRemonter) await DemonterAsync(c);
            (_cfg.MajTentee, _cfg.MajTenteeLe) = (annonce.Version, DateTime.Now);
            _cfg.Enregistrer();
            try { MiseAJour.LancerInstallation(installateur, annonce); }
            catch
            {
                _quitter = false;
                foreach (var c in aRemonter) Monter(c, silencieux: true);
                throw;
            }
            Fermer();
        }
        catch (Exception ex)
        {
            _derniereRecherche = debut;   // pas de réseau, GitHub injoignable… : nouvel essai dans 30 minutes
            if (manuel) Bulle("Mise à jour impossible : " + ex.Message, ToolTipIcon.Error);
        }
        finally { _majEnCours = false; }
    }

    /// <summary>Icône dessinée : nuage blanc sur fond bleu.</summary>
    private static Icon CreerIcone()
    {
        using var bmp = new Bitmap(32, 32);
        using (var g = Graphics.FromImage(bmp))
        {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            using var fond = new SolidBrush(Color.FromArgb(0, 80, 215));
            using var chemin = new GraphicsPath();
            chemin.AddArc(0, 0, 10, 10, 180, 90);
            chemin.AddArc(21, 0, 10, 10, 270, 90);
            chemin.AddArc(21, 21, 10, 10, 0, 90);
            chemin.AddArc(0, 21, 10, 10, 90, 90);
            chemin.CloseFigure();
            g.FillPath(fond, chemin);
            using var blanc = new SolidBrush(Color.White);
            g.FillEllipse(blanc, 5, 13, 11, 10);
            g.FillEllipse(blanc, 10, 8, 13, 13);
            g.FillEllipse(blanc, 17, 12, 10, 10);
            g.FillRectangle(blanc, 10, 17, 12, 6);
        }
        return Icon.FromHandle(bmp.GetHicon());
    }
}
