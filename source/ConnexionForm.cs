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
    private readonly string? _lettreGardee;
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
    private readonly Label _lblRegion, _lblEndpoint, _lblAcces, _lblSecrete, _lblBucket;
    // Services autres que S3
    private readonly TextBox _port = new() { Width = 80, PlaceholderText = "par défaut" };
    private readonly ComboBox _securite = new() { DropDownStyle = ComboBoxStyle.DropDownList, Width = 260 };
    private readonly ComboBox _typeDav = new() { DropDownStyle = ComboBoxStyle.DropDownList, Width = 260 };
    private readonly TextBox _fichierCle = new() { Width = 170, PlaceholderText = "facultatif" };
    private readonly TextBox _phrase = new() { Width = 260, UseSystemPasswordChar = true };
    private readonly TextBox _racine = new() { Width = 260 };
    private readonly Button _connecter = new() { Text = "Se connecter…", AutoSize = true, Margin = new Padding(0, 0, 4, 0) };
    private readonly LinkLabel _guide = new() { Text = "Comment obtenir ces identifiants ?", AutoSize = true };
    private readonly List<(Label Libelle, Control Champ, Func<Fournisseur, bool> Visible)> _lignes = new();
    private Fournisseur[] _choix = Array.Empty<Fournisseur>();
    private static readonly (string Valeur, string Nom)[] Securites =
        { ("explicite", "FTPS (chiffré, recommandé)"), ("implicite", "FTPS implicite (ancien, port 990)"), ("aucune", "FTP simple (rien n'est chiffré)") };
    private static readonly (string Valeur, string Nom)[] TypesDav = { ("nextcloud", "Nextcloud"), ("owncloud", "ownCloud"), ("other", "Autre serveur WebDAV") };
    /// <summary>Réglages et secrets du dernier compte préparé : évite de tout refaire entre « Tester » et « Enregistrer ».</summary>
    private string? _comptePret;
    private bool _connecte;
    private string _nomAuto = "";
    private CancellationTokenSource? _connexionEnCours;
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

        _choix = new[]
        {
            Fournisseur.OVH, Fournisseur.Storj, Fournisseur.BackblazeB2, Fournisseur.AmazonS3, Fournisseur.GoogleCloud, Fournisseur.AutreS3, Fournisseur.Azure,
            Fournisseur.GoogleDrive, Fournisseur.OneDrive, Fournisseur.Dropbox, Fournisseur.Box,
            Fournisseur.WebDav, Fournisseur.Sftp, Fournisseur.Ftp, Fournisseur.Smb
        };
        _fournisseur.MaxDropDownItems = _choix.Length;
        foreach (var f in _choix) _fournisseur.Items.Add(Connexion.NomFournisseur(f));
        _fournisseur.SelectedIndex = Array.IndexOf(_choix, origine.Fournisseur);
        _region.Items.AddRange(Config.Regions(origine.Fournisseur));
        foreach (var x in Securites) _securite.Items.Add(x.Nom);
        _securite.SelectedIndex = Math.Max(0, Array.FindIndex(Securites, x => x.Valeur == origine.SecuriteFtp));
        foreach (var x in TypesDav) _typeDav.Items.Add(x.Nom);
        _typeDav.SelectedIndex = Math.Max(0, Array.FindIndex(TypesDav, x => x.Valeur == origine.TypeWebDav));
        _port.Text = origine.Port > 0 ? origine.Port.ToString() : "";
        _fichierCle.Text = origine.FichierCle;
        _racine.Text = origine.Racine;
        _connecte = !nouveau && origine.ParNavigateur && File.Exists(origine.FichierCompte);
        if (nouveau) _nomAuto = origine.NomAffiche;
        _region.Text = origine.Region;
        _endpoint.Text = origine.EstS3 ? origine.EndpointPerso : origine.Hote;
        _bucket.Items.Add(Connexion.TousLesBuckets);
        _bucket.Text = origine.AvecBuckets ? origine.Bucket : "";
        _lettreGardee = nouveau ? null : origine.Lecteur[..1];
        RemplirLettres(origine.Lecteur[..1]);
        // Une clé USB a pu être branchée ou retirée depuis l'ouverture de la fenêtre.
        _lettre.DropDown += (_, _) => RemplirLettres(_lettre.SelectedItem?.ToString() ?? origine.Lecteur[..1]);
        _nom.Text = origine.NomAffiche;
        _cacheGo.Value = Math.Clamp(origine.CacheMaxGo, 1, 2000);
        _cacheJours.Value = Math.Clamp(origine.CacheJours, 1, 365);
        _emplacement.Text = origine.EmplacementCache;
        _rafraichir.Value = Math.Clamp(origine.RafraichissementSecondes, 15, 3600);
        _monter.Checked = origine.MonterAuDemarrage;

        var existantes = nouveau ? null : Identifiants.Lire(origine.Cible);
        _clesExistantes = existantes != null;
        if (existantes is { } e) _cleAcces.Text = origine.EstS3 ? e.CleAcces : origine.Utilisateur;

        var t = new TableLayoutPanel { ColumnCount = 2, AutoSize = true };
        Label Ligne(string libelle, Control c)
        {
            var lbl = new Label { Text = libelle, AutoSize = true, Anchor = AnchorStyles.Right, Margin = new Padding(3, 7, 3, 3) };
            t.Controls.Add(lbl);
            t.Controls.Add(c);
            return lbl;
        }
        Label LigneSi(string libelle, Control c, Func<Fournisseur, bool> visible)
        {
            var lbl = Ligne(libelle, c);
            _lignes.Add((lbl, c, visible));
            return lbl;
        }
        Ligne("Fournisseur :", _fournisseur);
        _lblRegion = LigneSi("Région :", _region, f => Config.Regions(f).Length > 0);
        _lblEndpoint = LigneSi("Adresse S3 (endpoint) :", _endpoint, f => f is Fournisseur.AutreS3 or Fournisseur.WebDav || Serveur(f));
        LigneSi("Port :", _port, Serveur);
        LigneSi("Type de serveur :", _typeDav, f => f == Fournisseur.WebDav);
        LigneSi("Sécurité :", _securite, f => f == Fournisseur.Ftp);
        var ligneBucket = new FlowLayoutPanel { AutoSize = true, WrapContents = false, Margin = Padding.Empty };
        ligneBucket.Controls.Add(_bucket);
        ligneBucket.Controls.Add(_lister);
        ligneBucket.Controls.Add(_plusieurs);
        _lblBucket = LigneSi("Bucket :", ligneBucket, AvecBuckets);
        Ligne("Lettre de lecteur :", _lettre);
        Ligne("Nom affiché :", _nom);
        _lblAcces = LigneSi("Identifiant de clé d'accès :", _cleAcces, AvecCles);
        _lblSecrete = LigneSi("Clé d'accès secrète :", _cleSecrete, AvecCles);
        var ligneCle = new FlowLayoutPanel { AutoSize = true, WrapContents = false, Margin = Padding.Empty };
        var choisirCle = new Button { Text = "Parcourir…", AutoSize = true, Margin = new Padding(4, 0, 0, 0) };
        choisirCle.Click += (_, _) =>
        {
            using var d = new OpenFileDialog { Title = "Clé privée SSH", InitialDirectory = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), ".ssh") };
            if (d.ShowDialog(this) == DialogResult.OK) _fichierCle.Text = d.FileName;
        };
        ligneCle.Controls.AddRange(new Control[] { _fichierCle, choisirCle });
        LigneSi("Ou fichier de clé privée :", ligneCle, f => f == Fournisseur.Sftp);
        LigneSi("Phrase secrète de la clé :", _phrase, f => f == Fournisseur.Sftp);
        LigneSi("", _guide, f => f == Fournisseur.GoogleDrive);
        LigneSi("Compte :", _connecter, ParNavigateur);
        LigneSi("Dossier de départ :", _racine, f => !AvecBuckets(f));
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
        _connecter.Click += async (_, _) => await ConnecterAsync();
        _guide.LinkClicked += (_, _) => System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(GuideGoogle) { UseShellExecute = true });
        FormClosed += (_, _) =>
        {
            _connexionEnCours?.Cancel();
            try { File.Delete(Provisoire); } catch (Exception ex) when (ex is IOException or UnauthorizedAccessException) { }
        };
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
        ok.Click += async (_, _) => await EnregistrerAsync(ok);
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

    private const string GuideGoogle = "https://github.com/UniversalOverrun/cirrova/blob/main/GOOGLE-DRIVE.md";

    private Fournisseur FournisseurChoisi => _choix[_fournisseur.SelectedIndex];
    private static bool Serveur(Fournisseur f) => f is Fournisseur.Sftp or Fournisseur.Ftp or Fournisseur.Smb;
    private static bool AvecBuckets(Fournisseur f) => new Connexion { Fournisseur = f }.AvecBuckets;
    private static bool ParNavigateur(Fournisseur f) => new Connexion { Fournisseur = f }.ParNavigateur;
    private static bool AvecCles(Fournisseur f) => !ParNavigateur(f) || f == Fournisseur.GoogleDrive;

    private void MajFournisseur()
    {
        var f = FournisseurChoisi;
        foreach (var (libelle, champ, visible) in _lignes) libelle.Visible = champ.Visible = visible(f);
        var regions = Config.Regions(f);
        if (regions.Length > 0 && !regions.SequenceEqual(_region.Items.Cast<string>()))
        {
            _region.Items.Clear();
            _region.Items.AddRange(regions);
            _region.Text = f == _origine.Fournisseur ? _origine.Region : regions[0];
        }
        _lblRegion.Text = f == Fournisseur.OVH ? "Région OVH :" : "Région :";
        _lblBucket.Text = f == Fournisseur.Azure ? "Conteneur :" : "Bucket :";
        _lister.Text = f == Fournisseur.Azure ? "Lister mes conteneurs" : "Lister mes buckets";
        (_lblEndpoint.Text, _endpoint.PlaceholderText) = f switch
        {
            Fournisseur.WebDav => ("Adresse WebDAV :", "https://…/remote.php/dav/files/utilisateur"),
            Fournisseur.Smb => ("Serveur :", "192.168.1.10 ou nom du PC"),
            Fournisseur.Sftp or Fournisseur.Ftp => ("Serveur :", "serveur.exemple.com"),
            _ => ("Adresse S3 (endpoint) :", "https://s3.exemple.com")
        };
        (_lblAcces.Text, _lblSecrete.Text) = f switch
        {
            Fournisseur.Azure => ("Compte de stockage :", "Clé du compte :"),
            Fournisseur.GoogleDrive => ("Client ID :", "Client secret :"),
            Fournisseur.BackblazeB2 => ("keyID :", "applicationKey :"),
            Fournisseur.GoogleCloud => ("Clé d'accès HMAC :", "Code secret HMAC :"),
            _ when new Connexion { Fournisseur = f }.EstS3 => ("Identifiant de clé d'accès :", "Clé d'accès secrète :"),
            _ => ("Utilisateur :", "Mot de passe :")
        };
        _cleSecrete.PlaceholderText = _clesExistantes && f == _origine.Fournisseur ? "inchangé (laisser vide)" : "";
        _phrase.PlaceholderText = _cleSecrete.PlaceholderText != "" ? _cleSecrete.PlaceholderText : "si la clé en a une";
        _racine.PlaceholderText = f == Fournisseur.Smb ? "partage, ou partage/dossier" : "facultatif, ex. Travail/Projets";
        MajConnecte(_connecte && f == _origine.Fournisseur);
        _aide.Text = f switch
        {
            Fournisseur.OVH => "Clés S3 : espace client OVHcloud > Public Cloud > Object Storage > Utilisateurs S3.",
            Fournisseur.Storj => "Clés S3 : console Storj > Access Keys > « S3 Credentials ». Adresse utilisée : gateway.storjshare.io.",
            Fournisseur.BackblazeB2 => "Clé : console Backblaze > Application Keys > « Add a New Application Key » (pas la clé principale). La région est dans l'« Endpoint » affiché sur la page du bucket.",
            Fournisseur.AmazonS3 => "Clé : console AWS > IAM > Utilisateurs > Informations d'identification de sécurité. La région est celle du bucket.",
            Fournisseur.GoogleCloud => "Clé HMAC : console Google Cloud > Cloud Storage > Paramètres > Interopérabilité. " + Connexion.SansVersions,
            Fournisseur.AutreS3 => "Tout service compatible Amazon S3 (Wasabi, Scaleway, Cloudflare R2, MinIO…).",
            Fournisseur.Azure => "Clé : portail Azure > ton compte de stockage > Clés d'accès. " + Connexion.SansVersions,
            Fournisseur.GoogleDrive => "Google demande à chacun de créer ses propres identifiants (gratuit, une seule fois). " + Connexion.SansVersions,
            Fournisseur.Dropbox or Fournisseur.OneDrive or Fournisseur.Box => "La connexion se fait sur le site du service, dans ton navigateur. Il demande d'autoriser « rclone », le moteur de Cirrova. " + Connexion.SansVersions,
            Fournisseur.WebDav => "Nextcloud : l'adresse est dans Fichiers > Paramètres des fichiers, et un « mot de passe d'application » se crée dans Paramètres > Sécurité. " + Connexion.SansVersions,
            Fournisseur.Ftp => "FTP simple envoie le mot de passe et les fichiers en clair : à réserver à ton réseau local. " + Connexion.SansVersions,
            Fournisseur.Smb => "Le serveur doit être sur ton réseau local ou ton VPN. Compte d'un domaine : DOMAINE\\utilisateur. " + Connexion.SansVersions,
            _ => Connexion.SansVersions
        };
        // Nom proposé, tant qu'il n'a pas été choisi à la main.
        if (_nomAuto != "" && _nom.Text == _nomAuto && f != _origine.Fournisseur)
        {
            var nom = "Cloud " + Connexion.NomFournisseur(f).Split(" (")[0].Replace("/", "").Replace("  ", " ");
            _nom.Text = _nomAuto = nom;
        }
    }

    private void MajConnecte(bool oui)
    {
        _connecte = oui;
        _connecter.Text = _connexionEnCours != null ? "Annuler la connexion" : oui ? "Connecté. Changer de compte…" : "Se connecter…";
    }

    /// <summary>Compte de travail de cette fenêtre : l'ancien reste intact jusqu'à « Enregistrer ».</summary>
    private string Provisoire => Path.Combine(Config.Sous("comptes"), _origine.Id + ".provisoire");

    /// <summary>Rend les clés ou le compte utilisables par rclone, pour tester, lister ou enregistrer.</summary>
    private async Task PreparerAccesAsync(Connexion c)
    {
        if (c.EstS3) { SauverCles(c); return; }
        // Compte inchangé : son fichier sert directement, car une copie pourrait garder seule un jeton renouvelé (Box).
        if (c.ParNavigateur)
        {
            c.CompteProvisoire = File.Exists(Provisoire) ? Provisoire : null;
            return;
        }
        c.CompteProvisoire = Provisoire;
        var secrets = new SecretsCompte(_cleSecrete.Text, _phrase.Text);
        var etat = System.Text.Json.JsonSerializer.Serialize(new { c.Fournisseur, Reglages = Comptes.Parametres(c, secrets) });
        if (_comptePret == etat && File.Exists(Provisoire)) return;
        _comptePret = null;
        var nouveau = c.Fournisseur != _origine.Fournisseur || !File.Exists(_origine.FichierCompte);
        if (!nouveau)
        {
            File.Copy(_origine.FichierCompte, Provisoire, overwrite: true);
            // Autre serveur : l'identité de l'ancien ne vaut plus.
            if (secrets == new SecretsCompte() && (c.Hote != _origine.Hote || c.Port != _origine.Port || c.Utilisateur != _origine.Utilisateur))
                throw new InvalidOperationException("le serveur ou l'utilisateur a changé : saisis de nouveau le mot de passe.");
        }
        await Comptes.CreerAsync(c, secrets, nouveau);
        _comptePret = etat;
    }

    private async Task ConnecterAsync()
    {
        if (_connexionEnCours != null) { _connexionEnCours.Cancel(); return; }
        var c = Lire();
        if (Prerequis.CheminRclone() == null) { Afficher("rclone n'est pas installé : utilise « Installer les prérequis » dans le menu de l'icône.", false); return; }
        var secret = _cleSecrete.Text;
        if (c.Fournisseur == Fournisseur.GoogleDrive && (c.Utilisateur == "" || secret == ""))
        {
            Afficher("Colle d'abord le Client ID et le Client secret (« Comment obtenir ces identifiants ? »).", false);
            return;
        }
        c.CompteProvisoire = Provisoire;
        _connexionEnCours = new CancellationTokenSource(TimeSpan.FromMinutes(5));
        MajConnecte(false);
        _fournisseur.Enabled = false;
        Afficher("Ton navigateur s'ouvre : connecte-toi, accepte, puis reviens ici.", true);
        var reussi = false;
        try
        {
            await Comptes.CreerAsync(c, new SecretsCompte(secret), nouveau: true, _connexionEnCours.Token);
            reussi = true;
            Afficher($"Compte {Connexion.NomFournisseur(c.Fournisseur)} connecté. Clique « Enregistrer ».", true);
        }
        catch (OperationCanceledException) { Afficher("Connexion annulée.", false); }
        catch (Exception ex) { Afficher("Échec : " + Traduire(ex.Message), false); }
        finally
        {
            _connexionEnCours.Dispose();
            _connexionEnCours = null;
            if (!reussi) try { File.Delete(Provisoire); } catch (IOException) { }
            if (!IsDisposed) { _fournisseur.Enabled = true; MajConnecte(reussi); }
        }
    }

    private static bool AvecHote(Fournisseur f) => f == Fournisseur.WebDav || Serveur(f);

    /// <summary>Lettres libres : ni prises dans Windows, ni réservées par un autre lecteur de Cirrova, même démonté.</summary>
    private List<string> LettresLibres()
    {
        var prises = Lettres.Occupees();
        prises.UnionWith(_autres.Select(a => a.Lecteur[..1]));
        return Lettres.Libres(prises, _lettreGardee);
    }

    private void RemplirLettres(string voulue)
    {
        var libres = LettresLibres();
        if (!libres.SequenceEqual(_lettre.Items.Cast<string>()))
        {
            _lettre.Items.Clear();
            _lettre.Items.AddRange(libres.ToArray());
        }
        _lettre.SelectedItem = Lettres.Choisir(libres, voulue);
    }

    private Connexion Lire()
    {
        var c = _origine.Copie();
        c.Fournisseur = FournisseurChoisi;
        c.Region = _region.Text.Trim().ToLowerInvariant();
        c.Bucket = c.AvecBuckets ? _bucket.Text.Trim() : Connexion.BucketUnique;
        if (c.EstS3) c.EndpointPerso = _endpoint.Text.Trim();
        else
        {
            c.Hote = AvecHote(c.Fournisseur) ? _endpoint.Text.Trim() : "";
            c.Port = Serveur(c.Fournisseur) && int.TryParse(_port.Text.Trim(), out var port) ? port : 0;
            c.Utilisateur = AvecCles(c.Fournisseur) ? _cleAcces.Text.Trim() : "";
            var racine = _racine.Text.Trim().Replace('\\', '/');
            // SFTP et FTP : « / » au début part de la racine du serveur, sinon du dossier de l'utilisateur.
            var absolu = racine.StartsWith('/') && (c.Fournisseur is Fournisseur.Sftp or Fournisseur.Ftp);
            c.Racine = c.AvecBuckets ? "" : (absolu ? "/" : "") + racine.Trim('/');
            c.SecuriteFtp = Securites[_securite.SelectedIndex].Valeur;
            c.TypeWebDav = TypesDav[_typeDav.SelectedIndex].Valeur;
            c.FichierCle = c.Fournisseur == Fournisseur.Sftp ? _fichierCle.Text.Trim() : "";
        }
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
        if (ErreurService(c) is { } es) return es;
        if (c.Tous || !c.AvecBuckets) { }
        else if (c.ListeBuckets.Count == 0) return c.Fournisseur == Fournisseur.Azure ? "Indique le nom du conteneur, ou clique « Lister mes conteneurs »." : "Indique le nom du bucket, ou clique « Lister mes buckets ».";
        else foreach (var b in c.ListeBuckets) if (ErreurBucket(b, c.Fournisseur) is { } eb) return c.Multi ? $"« {b} » : {eb}" : eb;
        if (string.IsNullOrWhiteSpace(c.NomAffiche) || c.NomAffiche.IndexOfAny(new[] { '\\', '/', ':', '*', '?', '"', '<', '>', '|' }) >= 0)
            return "Le nom affiché ne doit pas contenir \\ / : * ? \" < > |";
        if (_autres.Any(a => a.NomAffiche.Equals(c.NomAffiche, StringComparison.OrdinalIgnoreCase)))
            return "Un autre lecteur porte déjà ce nom.";
        if (_autres.Any(a => a.Lettre.Equals(c.Lettre, StringComparison.OrdinalIgnoreCase)))
            return "Un autre lecteur utilise déjà cette lettre.";
        if (_lettre.SelectedItem == null) return "Toutes les lettres de lecteur sont déjà utilisées sur ce PC : libères-en une dans Windows.";
        if (!LettresLibres().Contains(c.Lecteur[..1])) return $"La lettre {c.Lecteur} vient d'être prise par un autre lecteur de ce PC : choisis-en une autre.";
        return null;
    }

    /// <summary>Ce qui manque pour joindre le service, avant même de choisir un bucket.</summary>
    private string? ErreurService(Connexion c)
    {
        if (Config.Regions(c.Fournisseur).Length > 0 && string.IsNullOrWhiteSpace(c.Region)) return $"Indique la région (ex. {Config.Regions(c.Fournisseur)[0]}).";
        if (c.Fournisseur == Fournisseur.AutreS3 && !Uri.TryCreate(c.EndpointPerso, UriKind.Absolute, out _))
            return "Indique l'adresse S3 complète, ex. https://s3.exemple.com";
        if (c.Fournisseur == Fournisseur.WebDav && !(Uri.TryCreate(c.Hote, UriKind.Absolute, out var u) && u.Scheme is "https" or "http"))
            return "Indique l'adresse WebDAV complète, ex. https://nuage.exemple.com/remote.php/dav/files/utilisateur";
        if (Serveur(c.Fournisseur) && (c.Hote == "" || c.Hote.IndexOfAny(new[] { '/', '\\', ' ' }) >= 0))
            return "Indique seulement le nom ou l'adresse IP du serveur, sans ftp:// ni dossier.";
        if (Serveur(c.Fournisseur) && _port.Text.Trim() != "" && c.Port is < 1 or > 65535) return "Le port est un nombre entre 1 et 65535 (vide = celui par défaut).";
        if (c.Fournisseur == Fournisseur.Smb && c.Racine == "") return "Dossier de départ : indique le nom du partage (ex. public, ou public/Documents).";
        if (c.FichierCle != "" && !File.Exists(c.FichierCle)) return "Le fichier de clé privée est introuvable.";
        if (c.ParNavigateur) return _connecte ? null : "Clique d'abord « Se connecter… ».";
        return ErreurCles();
    }

    /// <summary>Vérifie le nom du bucket (règles S3) et repère une adresse collée par erreur.</summary>
    private static string? ErreurBucket(string b, Fournisseur f)
    {
        if (b == Connexion.TousLesBuckets) return null;
        if (string.IsNullOrWhiteSpace(b)) return "Indique le nom du bucket, ou clique « Lister mes buckets ».";
        if (b.Contains("://") || b.StartsWith("www.", StringComparison.OrdinalIgnoreCase)
            || b.Contains("storjshare", StringComparison.OrdinalIgnoreCase) || b.Contains("cloud.ovh.net", StringComparison.OrdinalIgnoreCase))
            return "Le champ Bucket attend le nom du bucket (ex. mes-fichiers), pas une adresse internet. L'adresse du service est déjà réglée par le fournisseur. Clique « Lister mes buckets » pour choisir.";
        if (b.Contains('/') || b.Contains('\\'))
            return "Le nom du bucket ne doit pas contenir de / ni de \\.";
        if (b.Length < 3 || b.Length > 63 || b.Any(ch => !(char.IsAsciiLetterLower(ch) || char.IsAsciiDigit(ch) || ch == '-' || ch == '.'
            || (f == Fournisseur.GoogleCloud && ch == '_') || (f == Fournisseur.BackblazeB2 && char.IsAsciiLetterUpper(ch)))))
            return "Nom de bucket invalide : 3 à 63 caractères, minuscules, chiffres, tirets ou points.";
        return null;
    }

    /// <summary>Traduit les erreurs S3 courantes en français.</summary>
    private string Traduire(string erreur)
    {
        if (!new Connexion { Fournisseur = FournisseurChoisi }.EstS3) return Comptes.Traduire(erreur) ?? Resume(erreur);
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
        string Champ(Label l) => l.Text.TrimEnd(' ', ':');
        if (string.IsNullOrWhiteSpace(_cleAcces.Text)) return $"Remplis le champ « {Champ(_lblAcces)} ».";
        var deja = _clesExistantes && FournisseurChoisi == _origine.Fournisseur;
        if (!deja && _cleSecrete.Text == "" && !(FournisseurChoisi == Fournisseur.Sftp && _fichierCle.Text.Trim() != ""))
            return $"Remplis le champ « {Champ(_lblSecrete)} ».";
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
        if (ErreurService(c) is { } es) { Afficher(es, false); return false; }
        if (Prerequis.CheminRclone() == null) { Afficher("rclone n'est pas installé : utilise « Installer les prérequis » dans le menu de l'icône.", false); return false; }
        _lister.Enabled = false;
        Afficher("Recherche des buckets…", true);
        try
        {
            await PreparerAccesAsync(c);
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
        catch (Exception ex) { Afficher("Échec : " + (c.EstS3 ? ex.Message : Traduire(ex.Message)), false); return false; }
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
            await PreparerAccesAsync(c);
            var cibles = c.Multi ? c.ListeBuckets.Select(b => $"cnx:{b}").ToList() : new List<string> { c.Chemin };
            foreach (var cible in cibles)
            {
                var (code, erreur) = c.EstS3 ? await Rclone.ExecuterAsync(c, "lsf", cible, "--max-depth", "1", "--low-level-retries", "1", "--retries", "1")
                    : await Comptes.TesterAsync(c, cible);
                if (code != 0) { Afficher((c.AvecBuckets ? $"Échec ({cible[4..]}) : " : "Échec : ") + Traduire(erreur), false); return; }
            }
            Afficher(!c.AvecBuckets ? $"Connexion réussie à {Connexion.NomFournisseur(c.Fournisseur)}." : c.Tous ? "Connexion réussie à tous les buckets du compte."
                : c.Multi ? $"Connexion réussie aux {cibles.Count} buckets."
                : $"Connexion réussie au bucket « {c.Bucket} ».", true);
        }
        catch (Exception ex) { Afficher("Échec : " + (c.EstS3 ? ex.Message : Traduire(ex.Message)), false); }
        finally { b.Enabled = true; }
    }

    private static string Resume(string erreur)
    {
        var l = erreur.Split('\n').LastOrDefault(x => x.Contains("ERROR") || x.Contains("Failed")) ?? erreur;
        return l.Length > 300 ? l[..300] + "…" : l;
    }

    private async Task EnregistrerAsync(Button ok)
    {
        var c = Lire();
        var err = Valider(c) ?? ValiderCache(c);
        if (err != null) { Afficher(err, false); return; }
        // Le lecteur monté tient son compte à jour : le remplacer sous ses pieds perdrait un jeton.
        if (_monte && !(c.EstS3 && _origine.EstS3)) { Afficher("Démonte ce lecteur avant de modifier son compte.", false); return; }
        ok.Enabled = false;
        try
        {
            if (!c.EstS3 && Prerequis.CheminRclone() == null) throw new InvalidOperationException("rclone n'est pas installé.");
            await PreparerAccesAsync(c);
            if (!c.EstS3)
            {
                // SFTP : c'est ce premier contact qui retient l'identité du serveur.
                var (code, erreur) = await Comptes.TesterAsync(c, c.Multi ? $"cnx:{c.ListeBuckets[0]}" : c.Chemin);
                if (code != 0) { Afficher("Échec : " + Traduire(erreur), false); return; }
                var provisoire = c.CompteProvisoire;
                c.CompteProvisoire = null;
                if (provisoire != null) File.Move(provisoire, c.FichierCompte, overwrite: true);
                if (_origine.EstS3) Identifiants.Supprimer(_origine.Cible);
            }
            else if (!_origine.EstS3) { Comptes.Supprimer(_origine); Identifiants.Supprimer(_origine.Cible); }
            DeplacerCache(c);
            Resultat = c;
            DialogResult = DialogResult.OK;
        }
        catch (Exception ex) { Afficher("Impossible d'enregistrer : " + (c.EstS3 ? ex.Message : Traduire(ex.Message)), false); }
        finally { ok.Enabled = true; }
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
