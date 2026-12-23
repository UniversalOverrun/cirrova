using System.Text.Json;
using System.Text.Json.Serialization;

namespace Cirrova;

/// <summary>Services acceptés. Les noms sont écrits dans config.json : ne pas les renommer.</summary>
public enum Fournisseur
{
    OVH, Storj, AutreS3,
    BackblazeB2, AmazonS3, GoogleCloud,          // S3 aussi, avec une adresse connue
    Azure,                                       // des conteneurs, comme des buckets
    GoogleDrive, Dropbox, OneDrive, Box,         // un compte, connecté dans le navigateur
    Sftp, Ftp, WebDav, Smb                       // un serveur
}

/// <summary>Un lecteur réseau : un bucket, un compte ou un serveur monté sur une lettre. Aucun secret ici.</summary>
public sealed class Connexion
{
    public string Id { get; set; } = Guid.NewGuid().ToString("N")[..8];
    public Fournisseur Fournisseur { get; set; } = Fournisseur.OVH;
    public string Region { get; set; } = "gra";
    public string EndpointPerso { get; set; } = "";
    public string Bucket { get; set; } = "";

    /// <summary>Valeur spéciale : tous les buckets du compte dans un seul lecteur, un dossier par bucket.</summary>
    public const string TousLesBuckets = "(tous les buckets)";
    /// <summary>
    /// Services sans bucket : le compte ou le serveur entier (ou son dossier de départ) apparaît comme un seul bucket de
    /// ce nom. Il figure dans les verrous échangés avec les autres appareils : ne pas le changer.
    /// </summary>
    public const string BucketUnique = "Fichiers";
    [JsonIgnore] public bool Tous => Bucket == TousLesBuckets;
    /// <summary>Plusieurs buckets choisis, séparés par des virgules (« photos, documents »).</summary>
    [JsonIgnore] public List<string> ListeBuckets => Bucket.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries).ToList();
    [JsonIgnore] public bool Multi => !Tous && ListeBuckets.Count > 1;
    [JsonIgnore] public string Chemin => Tous || Multi ? "cnx:" : $"cnx:{Bucket.Trim()}";
    public string Lettre { get; set; } = "S";
    public string NomAffiche { get; set; } = "Cirrova";
    public string Serveur { get; set; } = "CLOUD";
    public int CacheMaxGo { get; set; } = 50;
    public int CacheJours { get; set; } = 30;
    public int RafraichissementSecondes { get; set; } = 30;
    /// <summary>Dossier choisi pour le cache (ex. D:\), vide = dossier de l'appli sur C:.</summary>
    public string EmplacementCache { get; set; } = "";
    public bool MonterAuDemarrage { get; set; } = true;
    /// <summary>Entrée du Gestionnaire d'identification qui garde les clés de ce lecteur.</summary>
    public string CibleIdentifiant { get; set; } = "";

    // ---------- Services autres que S3 (voir Comptes.cs) ----------

    /// <summary>Serveur (SFTP, FTP, SMB) ou adresse complète (WebDAV).</summary>
    public string Hote { get; set; } = "";
    /// <summary>Port du serveur, 0 = celui par défaut.</summary>
    public int Port { get; set; }
    /// <summary>Utilisateur du serveur, compte de stockage Azure ou « Client ID » de Google Drive.</summary>
    public string Utilisateur { get; set; } = "";
    /// <summary>Dossier de départ, vide = tout. Pour SMB : partage, puis dossier (« public/Documents »).</summary>
    public string Racine { get; set; } = "";
    /// <summary>FTP : « explicite » (FTPS), « implicite » (FTPS ancien) ou « aucune ».</summary>
    public string SecuriteFtp { get; set; } = "explicite";
    /// <summary>WebDAV : « nextcloud », « owncloud » ou « other ».</summary>
    public string TypeWebDav { get; set; } = "nextcloud";
    /// <summary>SFTP : fichier de clé privée, à la place du mot de passe.</summary>
    public string FichierCle { get; set; } = "";
    /// <summary>Compte en cours de saisie, pas encore enregistré.</summary>
    [JsonIgnore] public string? CompteProvisoire { get; set; }

    [JsonIgnore] public bool EstS3 => Fournisseur <= Fournisseur.GoogleCloud;
    /// <summary>Connexion par le navigateur, sans mot de passe donné à Cirrova.</summary>
    [JsonIgnore] public bool ParNavigateur => Fournisseur is Fournisseur.GoogleDrive or Fournisseur.Dropbox or Fournisseur.OneDrive or Fournisseur.Box;
    [JsonIgnore] public bool AvecBuckets => EstS3 || Fournisseur == Fournisseur.Azure;
    /// <summary>Anciennes versions et corbeille : versioning S3. Google Cloud a le sien, incompatible.</summary>
    [JsonIgnore] public bool VersionsDisponibles => EstS3 && Fournisseur != Fournisseur.GoogleCloud;
    public const string SansVersions = "Les anciennes versions et la corbeille de Cirrova marchent avec les clouds S3 (OVHcloud, Storj, Backblaze B2, Amazon S3…). " +
        "Pour ce service, utilise la corbeille et l'historique de son propre site, s'il en a.";
    /// <summary>Fichier chiffré où rclone garde le compte (jetons renouvelés, mots de passe).</summary>
    [JsonIgnore] public string FichierCompte => CompteProvisoire ?? Path.Combine(Config.Sous("comptes"), Id + ".conf");

    /// <summary>Ce que montre le lecteur, pour les listes.</summary>
    [JsonIgnore] public string Contenu => AvecBuckets ? Bucket : (Hote + (Racine == "" || Racine.StartsWith('/') ? Racine : "/" + Racine)).TrimStart('/') is { Length: > 0 } x ? x : "(tout le compte)";

    [JsonIgnore] public string Cible => !EstS3 ? $"{Appli.Nom}:Compte:{Id}" : string.IsNullOrEmpty(CibleIdentifiant) ? $"{Appli.Nom}:S3:{Id}" : CibleIdentifiant;

    [JsonIgnore]
    public string Endpoint => Fournisseur switch
    {
        Fournisseur.OVH => $"https://s3.{Region.Trim().ToLowerInvariant()}.io.cloud.ovh.net",
        Fournisseur.Storj => "https://gateway.storjshare.io",
        Fournisseur.BackblazeB2 => $"https://s3.{Region.Trim().ToLowerInvariant()}.backblazeb2.com",
        Fournisseur.AmazonS3 => $"https://s3.{Region.Trim().ToLowerInvariant()}.amazonaws.com",
        Fournisseur.GoogleCloud => "https://storage.googleapis.com",
        _ => EndpointPerso.Trim()
    };

    [JsonIgnore]
    public string FournisseurRclone => Fournisseur switch
    {
        Fournisseur.Storj => "Storj",
        Fournisseur.AmazonS3 => "AWS",
        Fournisseur.GoogleCloud => "GCS",
        _ => "Other"
    };

    [JsonIgnore] public string RegionRclone => Fournisseur is Fournisseur.Storj or Fournisseur.GoogleCloud ? "" : Region.Trim().ToLowerInvariant();
    [JsonIgnore] public string Lecteur => Lettre.TrimEnd(':').ToUpperInvariant() + ":";
    [JsonIgnore] public string NomVolume => $@"\\{Serveur}\{NomAffiche}";
    /// <summary>Dossier du cache, créé au besoin.</summary>
    [JsonIgnore] public string DossierCache
    {
        get
        {
            var d = CheminCache;
            Directory.CreateDirectory(d);
            return d;
        }
    }

    /// <summary>Dossier parent commun aux caches placés sur un emplacement choisi.</summary>
    public const string DossierParentCache = "Cache Cirrova";

    /// <summary>
    /// Dossier du cache d'un lecteur, sans le créer : {emplacement}\Cache Cirrova\{nom du lecteur},
    /// ou %APPDATA%\Cirrova\cache\{id} si aucun emplacement n'est choisi.
    /// </summary>
    [JsonIgnore] public string CheminCache => string.IsNullOrWhiteSpace(EmplacementCache)
        ? Path.Combine(Config.Dossier, "cache", Id)
        : Path.Combine(EmplacementCache.Trim(), DossierParentCache, NomAffiche.Trim().TrimEnd('.', ' '));

    [JsonIgnore] public string DossierJournal => Config.Sous(Path.Combine("journal", Id));

    /// <summary>« bucket/dossier/fichier » (chemin dans le cloud) → chemin relatif au lecteur, avec des \.</summary>
    public string? RelatifLecteur(string distant)
    {
        distant = distant.Trim('/');
        if (!Tous && !Multi)
        {
            var b = Bucket.Trim() + "/";
            if (!distant.StartsWith(b, StringComparison.Ordinal)) return null;
            distant = distant[b.Length..];
        }
        return distant.Length == 0 ? null : distant.Replace('/', '\\');
    }

    /// <summary>Chemin complet dans le lecteur (S:\dossier\fichier) d'un chemin du cloud.</summary>
    public string? CheminLecteur(string distant) => RelatifLecteur(distant) is { } r ? Lecteur + "\\" + r : null;

    public static string NomFournisseur(Fournisseur f) => f switch
    {
        Fournisseur.OVH => "OVHcloud",
        Fournisseur.Storj => "Storj",
        Fournisseur.BackblazeB2 => "Backblaze B2",
        Fournisseur.AmazonS3 => "Amazon S3",
        Fournisseur.GoogleCloud => "Google Cloud Storage",
        Fournisseur.Azure => "Microsoft Azure",
        Fournisseur.GoogleDrive => "Google Drive",
        Fournisseur.Dropbox => "Dropbox",
        Fournisseur.OneDrive => "OneDrive",
        Fournisseur.Box => "Box",
        Fournisseur.Sftp => "SFTP",
        Fournisseur.Ftp => "FTP / FTPS",
        Fournisseur.WebDav => "WebDAV (Nextcloud, ownCloud…)",
        Fournisseur.Smb => "SMB (partage Windows, NAS)",
        _ => "Autre S3"
    };

    public Connexion Copie() => (Connexion)MemberwiseClone();
}

/// <summary>Réglages de l'appli, stockés dans %APPDATA%\Cirrova\config.json.</summary>
public sealed class Config
{
    public int Version { get; set; } = 2;
    public List<Connexion> Connexions { get; set; } = new();
    public bool LancerAvecWindows { get; set; } = true;
    /// <summary>Met en lecture seule un fichier déjà ouvert ou modifié sur un autre PC.</summary>
    public bool VerrouEntrePc { get; set; } = true;
    /// <summary>Jusqu'à la 0.3 : simple oui/non. Lu une dernière fois pour respecter le choix déjà fait.</summary>
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public bool? MisesAJourAuto { get; set; }
    /// <summary>Mises à jour automatiques depuis GitHub : activées ou non, plages horaires.</summary>
    public ReglageMaj MisesAJour { get; set; } = new();
    /// <summary>Version lancée la dernière fois, pour annoncer qu'une mise à jour vient d'être installée.</summary>
    public string DerniereVersion { get; set; } = "";
    /// <summary>Dernière mise à jour automatique lancée : si elle échoue, elle n'est retentée que le lendemain.</summary>
    public string MajTentee { get; set; } = "";
    public DateTime MajTenteeLe { get; set; }

    public static readonly string[] RegionsOvh =
    {
        "gra", "rbx", "sbg", "eu-west-par", "eu-south-mil", "de", "uk", "waw",
        "bhs", "ca-east-tor", "sgp", "ap-southeast-syd", "ap-south-mum"
    };

    public static readonly string[] RegionsB2 = { "eu-central-003", "us-west-000", "us-west-001", "us-west-002", "us-west-004", "us-east-005", "ca-east-006" };
    public static readonly string[] RegionsAws =
    {
        "eu-west-3", "eu-west-1", "eu-west-2", "eu-central-1", "eu-south-1", "eu-north-1", "us-east-1", "us-east-2", "us-west-1", "us-west-2", "ca-central-1"
    };

    public static string[] Regions(Fournisseur f) => f switch
    {
        Fournisseur.OVH => RegionsOvh,
        Fournisseur.BackblazeB2 => RegionsB2,
        Fournisseur.AmazonS3 => RegionsAws,
        _ => Array.Empty<string>()
    };

    public static string Dossier
    {
        get
        {
            var d = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), Appli.Nom);
            Directory.CreateDirectory(d);
            return d;
        }
    }

    public static string Sous(string nom)
    {
        var d = Path.Combine(Dossier, nom);
        Directory.CreateDirectory(d);
        return d;
    }

    private static string Fichier => Path.Combine(Dossier, "config.json");
    private static readonly JsonSerializerOptions Options = new()
    {
        WriteIndented = true,
        Converters = { new JsonStringEnumConverter() }
    };

    public static Config Charger()
    {
        try
        {
            if (!File.Exists(Fichier)) return new Config();
            var json = File.ReadAllText(Fichier);
            var cfg = JsonSerializer.Deserialize<Config>(json, Options) ?? new Config();
            if (cfg.MisesAJourAuto is { } avant) { cfg.MisesAJour.Actives = avant; cfg.MisesAJourAuto = null; }
            return cfg;
        }
        catch (JsonException) { return new Config(); }
    }

    public void Enregistrer() => File.WriteAllText(Fichier, JsonSerializer.Serialize(this, Options));
}
