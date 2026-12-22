namespace Cirrova;

/// <summary>Ajout ou modification d'un lecteur : fournisseur, bucket, lettre, nom, clés, cache.</summary>
public sealed class ConnexionForm : Form
{
    private readonly ComboBox _fournisseur = new() { DropDownStyle = ComboBoxStyle.DropDownList, Width = 260 };
    private readonly ComboBox _region = new() { DropDownStyle = ComboBoxStyle.DropDown, Width = 260 };
    private readonly TextBox _endpoint = new() { Width = 260, PlaceholderText = "https://s3.exemple.com" };
    private readonly ComboBox _bucket = new() { DropDownStyle = ComboBoxStyle.DropDown, Width = 170 };
    private readonly Button _lister = new() { Text = "Lister mes buckets", AutoSize = true, Margin = new Padding(4, 0, 0, 0) };
    private readonly Button _plusieurs = new() { Text = "Choisir plusieurs…", AutoSize = true, Margin = new Padding(4, 0, 0, 0) };
    private string[] _bucketsTrouves = Array.Empty<string>();
    private readonly ComboBox _lettre = new() { DropDownStyle = ComboBoxStyle.DropDownList, Width = 80 };
    private readonly TextBox _nom = new() { Width = 260 };
    private readonly TextBox _cleAcces = new() { Width = 260 };
    private readonly TextBox _cleSecrete = new() { Width = 260, UseSystemPasswordChar = true };
    private readonly NumericUpDown _cacheGo = new() { Minimum = 1, Maximum = 2000, Width = 80 };
    private readonly TextBox _emplacement = new() { Width = 170, PlaceholderText = "par défaut (dossier de l'appli)" };
    private readonly Button _defaut = new() { Text = "Par défaut", AutoSize = true, Margin = new Padding(0, 0, 4, 0) };
    private readonly Button _ouvrirCache = new() { Text = "Ouvrir le dossier du cache", AutoSize = true, Margin = Padding.Empty };
    private readonly Button _parcourir = new() { Text = "Parcourir…", AutoSize = true, Margin = new Padding(4, 0, 0, 0) };
    private readonly Label _place = new() { AutoSize = true, MaximumSize = new Size(380, 0), ForeColor = SystemColors.GrayText };
    private readonly bool _monte;
    private readonly NumericUpDown _cacheJours = new() { Minimum = 1, Maximum = 365, Width = 80 };
    private readonly NumericUpDown _rafraichir = new() { Minimum = 15, Maximum = 3600, Width = 80 };
    private readonly CheckBox _monter = new() { Text = "Monter ce lecteur au lancement", AutoSize = true };
    private readonly Label _aide = new() { AutoSize = true, MaximumSize = new Size(270, 0), ForeColor = SystemColors.GrayText };
    private readonly Label _etat = new() { AutoSize = true, MaximumSize = new Size(440, 0) };
    private readonly Label _lblRegion, _lblEndpoint;
    private readonly Connexion _origine;
    private readonly IReadOnlyList<Connexion> _autres;
    private readonly bool _clesExistantes;

    public Connexion Resultat { get; private set; }

    public ConnexionForm(Connexion origine, IReadOnlyList<Connexion> autres, bool nouveau, bool monte = false)
    {
        _monte = monte;
        _origine = origine;
        _autres = autres;
        Resultat = origine;
        Text = nouveau ? "Ajouter un lecteur réseau" : $"Modifier « {origine.NomAffiche} »";
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = MinimizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        AutoSize = true;
        AutoSizeMode = AutoSizeMode.GrowAndShrink;
        Padding = new Padding(12);
        Font = new Font("Segoe UI", 9.5f);

        foreach (var f in Enum.GetValues<Fournisseur>()) _fournisseur.Items.Add(Connexion.NomFournisseur(f));
        _fournisseur.SelectedIndex = (int)origine.Fournisseur;
        _region.Items.AddRange(Config.RegionsOvh);
        _region.Text = origine.Region;
        _endpoint.Text = origine.EndpointPerso;
        _bucket.Items.Add(Connexion.TousLesBuckets);
        _bucket.Text = origine.Bucket;
        var prises = autres.Select(a => a.Lettre.ToUpperInvariant()).ToHashSet();
        for (var c = 'D'; c <= 'Z'; c++)
        {
            var l = c.ToString();
            if (!prises.Contains(l) || l == origine.Lettre.ToUpperInvariant()) _lettre.Items.Add(l);
        }
        _lettre.SelectedItem = _lettre.Items.Contains(origine.Lettre.ToUpperInvariant()) ? origine.Lettre.ToUpperInvariant() : _lettre.Items[^1];
        _nom.Text = origine.NomAffiche;
        _cacheGo.Value = Math.Clamp(origine.CacheMaxGo, 1, 2000);
        _cacheJours.Value = Math.Clamp(origine.CacheJours, 1, 365);
        _emplacement.Text = origine.EmplacementCache;
        _rafraichir.Value = Math.Clamp(origine.RafraichissementSecondes, 15, 3600);
        _monter.Checked = origine.MonterAuDemarrage;

        var existantes = nouveau ? null : Identifiants.Lire(origine.Cible);
        _clesExistantes = existantes != null;
        if (existantes is { } e) _cleAcces.Text = e.CleAcces;
        _cleSecrete.PlaceholderText = _clesExistantes ? "inchangée (laisser vide)" : "";

        var t = new TableLayoutPanel { ColumnCount = 2, AutoSize = true };
        Label Ligne(string libelle, Control c)
        {
            var lbl = new Label { Text = libelle, AutoSize = true, Anchor = AnchorStyles.Right, Margin = new Padding(3, 7, 3, 3) };
            t.Controls.Add(lbl);
            t.Controls.Add(c);
            return lbl;
        }
        Ligne("Fournisseur :", _fournisseur);
        _lblRegion = Ligne("Région OVH :", _region);
        _lblEndpoint = Ligne("Adresse S3 (endpoint) :", _endpoint);
        var ligneBucket = new FlowLayoutPanel { AutoSize = true, WrapContents = false, Margin = Padding.Empty };
        ligneBucket.Controls.Add(_bucket);
        ligneBucket.Controls.Add(_lister);
        ligneBucket.Controls.Add(_plusieurs);
        Ligne("Bucket :", ligneBucket);
        Ligne("Lettre de lecteur :", _lettre);
        Ligne("Nom affiché :", _nom);
        Ligne("Identifiant de clé d'accès :", _cleAcces);
        Ligne("Clé d'accès secrète :", _cleSecrete);
        Ligne("", _aide);
        Ligne("Taille max. du cache (Go) :", _cacheGo);
        var ligneCache = new FlowLayoutPanel { AutoSize = true, WrapContents = false, Margin = Padding.Empty };
        ligneCache.Controls.Add(_emplacement);
        ligneCache.Controls.Add(_parcourir);
        Ligne("Emplacement du cache :", ligneCache);
        var boutonsCache = new FlowLayoutPanel { AutoSize = true, WrapContents = false, Margin = Padding.Empty };
        boutonsCache.Controls.Add(_defaut);
        boutonsCache.Controls.Add(_ouvrirCache);
        Ligne("", boutonsCache);
        Ligne("", _place);
        Ligne("Purger le cache après (jours) :", _cacheJours);
        Ligne("Voir les autres PC sous (s) :", _rafraichir);
        Ligne("", _monter);

        _fournisseur.SelectedIndexChanged += (_, _) => MajFournisseur();
        MajFournisseur();
        _parcourir.Click += (_, _) =>
        {
            using var d = new FolderBrowserDialog { Description = "Disque ou dossier où garder le cache de ce lecteur", UseDescriptionForTitle = true };
            if (!string.IsNullOrWhiteSpace(_emplacement.Text)) d.InitialDirectory = _emplacement.Text;
            if (d.ShowDialog(this) != DialogResult.OK) return;
            if (ErreurEmplacement(d.SelectedPath) is { } err) { Afficher(err, false); return; }
            _emplacement.Text = d.SelectedPath;
        };
        _defaut.Click += (_, _) => _emplacement.Text = "";
        _ouvrirCache.Click += (_, _) => OuvrirCache();
        _emplacement.TextChanged += (_, _) => MajPlace();
        _nom.TextChanged += (_, _) => MajPlace();
        MajPlace();

        var tester = new Button { Text = "Tester la connexion", AutoSize = true };
        var ok = new Button { Text = "Enregistrer", AutoSize = true };
        var annuler = new Button { Text = "Annuler", AutoSize = true, DialogResult = DialogResult.Cancel };
        tester.Click += async (_, _) => await TesterAsync(tester);
        _lister.Click += async (_, _) => await ListerBucketsAsync();
        _plusieurs.Click += async (_, _) => await ChoisirPlusieursAsync();
        ok.Click += (_, _) => Enregistrer();
        AcceptButton = ok;
        CancelButton = annuler;

        var boutons = new FlowLayoutPanel { AutoSize = true };
        boutons.Controls.AddRange(new Control[] { tester, ok, annuler });
        var racine = new FlowLayoutPanel { FlowDirection = FlowDirection.TopDown, AutoSize = true, WrapContents = false };
        racine.Controls.Add(t);
        racine.Controls.Add(_etat);
        racine.Controls.Add(boutons);
        Controls.Add(racine);
    }

    /// <summary>Affiche la place libre sur le disque choisi pour le cache.</summary>
    private void MajPlace()
    {
        try
        {
            var dossier = CacheAffiche().CheminCache;
            var disque = new DriveInfo(Path.GetPathRoot(Path.GetFullPath(dossier))!);
            _place.Text = $"Dossier du cache : {dossier}\n" +
                          (string.IsNullOrWhiteSpace(_emplacement.Text) ? "(emplacement par défaut)\n" : "") +
                          $"Place libre sur {disque.Name.TrimEnd('\\')} : {disque.AvailableFreeSpace / 1e9:0.#} Go. " +
                          "Le cache s'arrête toujours avant de laisser moins de 5 Go libres.";
        }
        catch { _place.Text = "Disque introuvable."; }
    }

    /// <summary>Le lecteur tel qu'il est en train d'être saisi, pour calculer son dossier de cache.</summary>
    private Connexion CacheAffiche()
    {
        var c = _origine.Copie();
        c.EmplacementCache = _emplacement.Text.Trim();
        if (!string.IsNullOrWhiteSpace(_nom.Text)) c.NomAffiche = _nom.Text.Trim();
        return c;
    }

    private void OuvrirCache()
    {
        var d = new[] { CacheAffiche().CheminCache, _origine.CheminCache }.FirstOrDefault(Directory.Exists);
        if (d == null)
        {
            Afficher("Le cache est encore vide : il sera créé au premier montage du lecteur.", true);
            return;
        }
        System.Diagnostics.Process.Start("explorer.exe", $"\"{d}\"");
    }

    /// <summary>Refuse un emplacement sur un lecteur réseau (dont nos propres lecteurs cloud).</summary>
    private string? ErreurEmplacement(string emplacement)
    {
        if (string.IsNullOrWhiteSpace(emplacement)) return null;
        emplacement = emplacement.Trim();
        if (emplacement.StartsWith(@"\\")) return "Le cache ne peut pas aller sur un emplacement réseau : choisis un disque de ce PC (ex. D:).";
        if (!Path.IsPathFullyQualified(emplacement)) return "Emplacement du cache : choisis un dossier avec « Parcourir… » (ex. D:\\).";
        var racine = Path.GetPathRoot(Path.GetFullPath(emplacement))!;
        var lettre = racine.TrimEnd('\\').ToUpperInvariant();
        if (_autres.Append(_origine).Any(a => a.Lecteur.Equals(lettre, StringComparison.OrdinalIgnoreCase)) ||
            (_lettre.SelectedItem?.ToString() is { } l && (l + ":").Equals(lettre, StringComparison.OrdinalIgnoreCase)))
            return $"{lettre} est un lecteur cloud de l'appli : le cache doit être sur un disque de ce PC (ex. D:).";
        try
        {
            var t = new DriveInfo(racine).DriveType;
            if (t == DriveType.Network) return $"{lettre} est un lecteur réseau : le cache doit être sur un disque de ce PC (ex. D:).";
            if (t is DriveType.CDRom or DriveType.NoRootDirectory) return $"{lettre} n'est pas utilisable pour le cache.";
        }
        catch { return $"Le disque {lettre} est introuvable."; }
        return null;
    }

    private Fournisseur FournisseurChoisi => (Fournisseur)_fournisseur.SelectedIndex;

    private void MajFournisseur()
    {
        var f = FournisseurChoisi;
        _lblRegion.Visible = _region.Visible = f == Fournisseur.OVH;
        _lblEndpoint.Visible = _endpoint.Visible = f == Fournisseur.AutreS3;
        _aide.Text = f switch
        {
            Fournisseur.OVH => "Clés S3 : espace client OVHcloud > Public Cloud > Object Storage > Utilisateurs S3.",
            Fournisseur.Storj => "Clés S3 : console Storj > Access Keys > « S3 Credentials ». Adresse utilisée : gateway.storjshare.io.",
            _ => "Tout service compatible Amazon S3 (Wasabi, Scaleway, MinIO, AWS…)."
        };
    }

    private Connexion Lire()
    {
        var c = _origine.Copie();
        c.Fournisseur = FournisseurChoisi;
        c.Region = _region.Text.Trim().ToLowerInvariant();
        c.EndpointPerso = _endpoint.Text.Trim();
        c.Bucket = _bucket.Text.Trim();
        c.Lettre = _lettre.SelectedItem?.ToString() ?? "S";
        c.NomAffiche = _nom.Text.Trim();
        c.CacheMaxGo = (int)_cacheGo.Value;
        c.CacheJours = (int)_cacheJours.Value;
        c.EmplacementCache = _emplacement.Text.Trim();
        c.RafraichissementSecondes = (int)_rafraichir.Value;
        c.MonterAuDemarrage = _monter.Checked;
        return c;
    }

    private string? Valider(Connexion c)
    {
        if (c.Fournisseur == Fournisseur.OVH && string.IsNullOrWhiteSpace(c.Region)) return "Indique la région OVH (ex. gra).";
        if (c.Fournisseur == Fournisseur.AutreS3 && !Uri.TryCreate(c.EndpointPerso, UriKind.Absolute, out _))
            return "Indique l'adresse S3 complète, ex. https://s3.exemple.com";
        if (c.Tous) { }
        else if (c.ListeBuckets.Count == 0) return "Indique le nom du bucket, ou clique « Lister mes buckets ».";
        else foreach (var b in c.ListeBuckets) if (ErreurBucket(b) is { } eb) return c.Multi ? $"« {b} » : {eb}" : eb;
        if (string.IsNullOrWhiteSpace(c.NomAffiche) || c.NomAffiche.IndexOfAny(new[] { '\\', '/', ':', '*', '?', '"', '<', '>', '|' }) >= 0)
            return "Le nom affiché ne doit pas contenir \\ / : * ? \" < > |";
        if (_autres.Any(a => a.NomAffiche.Equals(c.NomAffiche, StringComparison.OrdinalIgnoreCase)))
            return "Un autre lecteur porte déjà ce nom.";
        if (_autres.Any(a => a.Lettre.Equals(c.Lettre, StringComparison.OrdinalIgnoreCase)))
            return "Un autre lecteur utilise déjà cette lettre.";
        return ErreurCles();
    }

    /// <summary>Vérifie le nom du bucket (règles S3) et repère une adresse collée par erreur.</summary>
    private static string? ErreurBucket(string b)
    {
        if (b == Connexion.TousLesBuckets) return null;
        if (string.IsNullOrWhiteSpace(b)) return "Indique le nom du bucket, ou clique « Lister mes buckets ».";
        if (b.Contains("://") || b.StartsWith("www.", StringComparison.OrdinalIgnoreCase)
            || b.Contains("storjshare", StringComparison.OrdinalIgnoreCase) || b.Contains("cloud.ovh.net", StringComparison.OrdinalIgnoreCase))
            return "Le champ Bucket attend le nom du bucket (ex. mes-fichiers), pas une adresse internet. L'adresse du service est déjà réglée par le fournisseur. Clique « Lister mes buckets » pour choisir.";
        if (b.Contains('/') || b.Contains('\\'))
            return "Le nom du bucket ne doit pas contenir de / ni de \\.";
        if (b.Length < 3 || b.Length > 63 || b.Any(ch => !(char.IsAsciiLetterLower(ch) || char.IsAsciiDigit(ch) || ch == '-' || ch == '.')))
            return "Nom de bucket invalide : 3 à 63 caractères, minuscules, chiffres, tirets ou points.";
        return null;
    }

    /// <summary>Traduit les erreurs S3 courantes en français.</summary>
    private static string Traduire(string erreur)
    {
        if (erreur.Contains("InvalidBucketName")) return "nom de bucket invalide.";
        if (erreur.Contains("NoSuchBucket") || erreur.Contains("directory not found")) return "ce bucket n'existe pas sur ce compte. Clique « Lister mes buckets ».";
        if (erreur.Contains("InvalidAccessKeyId")) return "identifiant de clé d'accès inconnu.";
        if (erreur.Contains("SignatureDoesNotMatch")) return "clé secrète incorrecte.";
        if (erreur.Contains("AccessDenied") || erreur.Contains("403")) return "accès refusé : ces clés n'ont pas les droits sur ce bucket.";
        if (erreur.Contains("no such host") || erreur.Contains("dial tcp")) return "serveur injoignable (connexion Internet ou adresse S3).";
        return Resume(erreur);
    }

    private string? ErreurCles()
    {
        if (string.IsNullOrWhiteSpace(_cleAcces.Text)) return "Indique l'identifiant de clé d'accès.";
        if (!_clesExistantes && string.IsNullOrEmpty(_cleSecrete.Text)) return "Indique la clé d'accès secrète.";
        return null;
    }

    private async Task ChoisirPlusieursAsync()
    {
        if (_bucketsTrouves.Length == 0 && !await ListerBucketsAsync(ouvrirListe: false)) return;
        var deja = Lire().ListeBuckets.ToHashSet();
        using var dlg = new Form
        {
            Text = "Choisir les buckets", FormBorderStyle = FormBorderStyle.FixedDialog, MaximizeBox = false, MinimizeBox = false,
            StartPosition = FormStartPosition.CenterParent, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink,
            Padding = new Padding(12), Font = Font
        };
        var liste = new CheckedListBox { Width = 300, Height = 220, CheckOnClick = true };
        foreach (var b in _bucketsTrouves) liste.Items.Add(b, deja.Contains(b));
        var ok = new Button { Text = "OK", AutoSize = true, DialogResult = DialogResult.OK };
        var annuler = new Button { Text = "Annuler", AutoSize = true, DialogResult = DialogResult.Cancel };
        var boutons = new FlowLayoutPanel { AutoSize = true };
        boutons.Controls.AddRange(new Control[] { ok, annuler });
        var racine = new FlowLayoutPanel { FlowDirection = FlowDirection.TopDown, AutoSize = true, WrapContents = false };
        racine.Controls.AddRange(new Control[]
        {
            new Label { Text = "Coche les buckets à afficher dans ce lecteur :", AutoSize = true }, liste, boutons
        });
        dlg.Controls.Add(racine);
        dlg.AcceptButton = ok;
        dlg.CancelButton = annuler;
        if (dlg.ShowDialog(this) != DialogResult.OK) return;
        var choix = liste.CheckedItems.Cast<string>().ToList();
        if (choix.Count == 0) { Afficher("Coche au moins un bucket.", false); return; }
        _bucket.Text = choix.Count == _bucketsTrouves.Length && choix.Count > 1 ? Connexion.TousLesBuckets : string.Join(", ", choix);
        Afficher(choix.Count == 1 ? $"Bucket choisi : {choix[0]}." : $"{choix.Count} buckets choisis : un dossier par bucket dans ce lecteur.", true);
    }

    private Task ListerBucketsAsync() => ListerBucketsAsync(ouvrirListe: true);

    private async Task<bool> ListerBucketsAsync(bool ouvrirListe)
    {
        var c = Lire();
        if (c.Fournisseur == Fournisseur.OVH && string.IsNullOrWhiteSpace(c.Region)) { Afficher("Indique d'abord la région OVH.", false); return false; }
        if (c.Fournisseur == Fournisseur.AutreS3 && !Uri.TryCreate(c.EndpointPerso, UriKind.Absolute, out _)) { Afficher("Indique d'abord l'adresse S3.", false); return false; }
        if (ErreurCles() is { } ec) { Afficher(ec, false); return false; }
        if (Prerequis.CheminRclone() == null) { Afficher("rclone n'est pas installé : utilise « Installer les prérequis » dans le menu de l'icône.", false); return false; }
        _lister.Enabled = false;
        Afficher("Recherche des buckets…", true);
        try
        {
            SauverCles(c);
            var (code, sortie, erreur) = await Rclone.ExecuterAvecSortieAsync(c, "lsf", "cnx:", "--dirs-only", "--low-level-retries", "1", "--retries", "1");
            if (code != 0) { Afficher("Échec : " + Traduire(erreur), false); return false; }
            var buckets = sortie.Split('\n', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries)
                .Select(x => x.TrimEnd('/')).Where(x => x.Length > 0).ToArray();
            _bucketsTrouves = buckets;
            var actuel = _bucket.Text;
            _bucket.Items.Clear();
            _bucket.Items.AddRange(buckets);
            _bucket.Items.Add(Connexion.TousLesBuckets);
            _bucket.Text = actuel;
            if (buckets.Length == 0) { Afficher("Connexion réussie, mais aucun bucket sur ce compte. Crée-en un dans la console du fournisseur.", false); return false; }
            var choisis = Lire().ListeBuckets;
            if (_bucket.Text != Connexion.TousLesBuckets && (choisis.Count == 0 || choisis.Any(b => !buckets.Contains(b)))) _bucket.SelectedIndex = 0;
            Afficher($"{buckets.Length} bucket(s) trouvé(s). Choisis-en un, « Choisir plusieurs… », ou « {Connexion.TousLesBuckets} ».", true);
            if (ouvrirListe) _bucket.DroppedDown = true;
            return true;
        }
        catch (Exception ex) { Afficher("Échec : " + ex.Message, false); return false; }
        finally { _lister.Enabled = true; }
    }

    private void SauverCles(Connexion c)
    {
        var secret = _cleSecrete.Text;
        if (string.IsNullOrEmpty(secret)) secret = Identifiants.Lire(c.Cible)?.CleSecrete ?? "";
        Identifiants.Enregistrer(c.Cible, _cleAcces.Text.Trim(), secret);
    }

    private async Task TesterAsync(Button b)
    {
        var c = Lire();
        var err = Valider(c);
        if (err != null) { Afficher(err, false); return; }
        if (Prerequis.CheminRclone() == null) { Afficher("rclone n'est pas installé : utilise « Installer les prérequis » dans le menu de l'icône.", false); return; }
        b.Enabled = false;
        Afficher("Test en cours…", true);
        try
        {
            SauverCles(c);
            var cibles = c.Multi ? c.ListeBuckets.Select(b => $"cnx:{b}").ToList() : new List<string> { c.Chemin };
            foreach (var cible in cibles)
            {
                var (code, erreur) = await Rclone.ExecuterAsync(c, "lsf", cible, "--max-depth", "1", "--low-level-retries", "1", "--retries", "1");
                if (code != 0) { Afficher($"Échec ({cible[4..]}) : " + Traduire(erreur), false); return; }
            }
            Afficher(c.Tous ? "Connexion réussie à tous les buckets du compte."
                : c.Multi ? $"Connexion réussie aux {cibles.Count} buckets."
                : $"Connexion réussie au bucket « {c.Bucket} ».", true);
        }
        catch (Exception ex) { Afficher("Échec : " + ex.Message, false); }
        finally { b.Enabled = true; }
    }

    private static string Resume(string erreur)
    {
        var l = erreur.Split('\n').LastOrDefault(x => x.Contains("ERROR") || x.Contains("Failed")) ?? erreur;
        return l.Length > 300 ? l[..300] + "…" : l;
    }

    private void Enregistrer()
    {
        var c = Lire();
        var err = Valider(c) ?? ValiderCache(c);
        if (err != null) { Afficher(err, false); return; }
        try
        {
            SauverCles(c);
            DeplacerCache(c);
            Resultat = c;
            DialogResult = DialogResult.OK;
        }
        catch (Exception ex) { Afficher("Impossible d'enregistrer : " + ex.Message, false); }
    }

    private bool CacheChange(Connexion c)
    {
        return !string.Equals(Path.GetFullPath(c.CheminCache), Path.GetFullPath(_origine.CheminCache), StringComparison.OrdinalIgnoreCase);
    }

    private static bool MemeDisque(string a, string b) =>
        string.Equals(Path.GetPathRoot(Path.GetFullPath(a)), Path.GetPathRoot(Path.GetFullPath(b)), StringComparison.OrdinalIgnoreCase);

    private string? ValiderCache(Connexion c)
    {
        if (!string.IsNullOrEmpty(c.EmplacementCache))
        {
            if (ErreurEmplacement(c.EmplacementCache) is { } err) return err;
            try { Directory.CreateDirectory(Path.GetDirectoryName(c.CheminCache)!); }
            catch (Exception ex) { return $"Emplacement du cache inutilisable : {ex.Message}"; }
        }
        if (!CacheChange(c)) return null;
        if (_monte) return "Démonte ce lecteur avant de changer son nom ou l'emplacement de son cache (le dossier du cache porte le nom du lecteur).";
        if (Directory.Exists(_origine.CheminCache) && Directory.Exists(c.CheminCache))
            return $"Le dossier « {c.CheminCache} » existe déjà : supprime-le ou choisis un autre emplacement.";
        // Même disque : le dossier est simplement renommé/déplacé, les fichiers en attente suivent.
        if (MemeDisque(_origine.CheminCache, c.CheminCache)) return null;
        var attente = Montage.FichiersEnAttente(_origine.CheminCache);
        if (attente > 0)
            return $"{attente} fichier(s) de l'ancien cache ne sont pas encore envoyés. Monte le lecteur, attends « Tout est synchronisé », démonte-le puis change l'emplacement.";
        return null;
    }

    /// <summary>Emplacement changé : l'ancien cache (sans fichier en attente) est supprimé pour libérer la place.</summary>
    private void DeplacerCache(Connexion c)
    {
        if (!CacheChange(c)) return;
        var ancien = _origine.CheminCache;
        if (!Directory.Exists(ancien)) return;
        if (MemeDisque(ancien, c.CheminCache) && !Directory.Exists(c.CheminCache))
        {
            Directory.CreateDirectory(Path.GetDirectoryName(c.CheminCache)!);
            Directory.Move(ancien, c.CheminCache);
            return;
        }
        Task.Run(() => { try { Directory.Delete(ancien, true); } catch { } });
    }

    private void Afficher(string msg, bool ok)
    {
        _etat.Text = msg;
        _etat.ForeColor = ok ? Color.DarkGreen : Color.Firebrick;
    }
}

public static class Demarrage
{
    private const string Cle = @"Software\Microsoft\Windows\CurrentVersion\Run";

    public static void Appliquer(bool actif)
    {
        // La clé n'existe pas toujours sur un compte Windows tout neuf : elle est créée au besoin.
        using var k = Microsoft.Win32.Registry.CurrentUser.CreateSubKey(Cle);
        if (actif && Environment.ProcessPath is { } exe) k.SetValue(Appli.Nom, $"\"{exe}\"");
        else k.DeleteValue(Appli.Nom, throwOnMissingValue: false);
    }
}
