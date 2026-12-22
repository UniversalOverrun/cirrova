using System.Text.Json;
using System.Text.Json.Serialization;

namespace Cirrova;

public enum Fournisseur { OVH, Storj, AutreS3 }

/// <summary>Un lecteur réseau : un bucket S3 monté sur une lettre. Aucun secret ici.</summary>
public sealed class Connexion
{
    public string Id { get; set; } = Guid.NewGuid().ToString("N")[..8];
    public Fournisseur Fournisseur { get; set; } = Fournisseur.OVH;
    public string Region { get; set; } = "gra";
    public string EndpointPerso { get; set; } = "";
    public string Bucket { get; set; } = "";

    /// <summary>Valeur spéciale : tous les buckets du compte dans un seul lecteur, un dossier par bucket.</summary>
    public const string TousLesBuckets = "(tous les buckets)";
    [JsonIgnore] public bool Tous => Bucket == TousLesBuckets;
    /// <summary>Plusieurs buckets choisis, séparés par des virgules (« photos, documents »).</summary>
    [JsonIgnore] public List<string> ListeBuckets => Bucket.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries).ToList();
    [JsonIgnore] public bool Multi => !Tous && ListeBuckets.Count > 1;
    [JsonIgnore] public string Chemin => Tous || Multi ? "cnx:" : $"cnx:{Bucket.Trim()}";
    /// <summary>Bucket qui reçoit l'historique partagé (le premier choisi).</summary>
    [JsonIgnore] public string? BucketJournal => Tous ? null : ListeBuckets.FirstOrDefault();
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

    [JsonIgnore] public string Cible => string.IsNullOrEmpty(CibleIdentifiant) ? $"{Appli.Nom}:S3:{Id}" : CibleIdentifiant;

    [JsonIgnore]
    public string Endpoint => Fournisseur switch
    {
        Fournisseur.OVH => $"https://s3.{Region.Trim().ToLowerInvariant()}.io.cloud.ovh.net",
        Fournisseur.Storj => "https://gateway.storjshare.io",
        _ => EndpointPerso.Trim()
    };

    [JsonIgnore]
    public string FournisseurRclone => Fournisseur switch
    {
        Fournisseur.Storj => "Storj",
        _ => "Other"
    };

    [JsonIgnore] public string RegionRclone => Fournisseur == Fournisseur.Storj ? "" : Region.Trim().ToLowerInvariant();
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
    [JsonIgnore] public string DossierJournalPartage => Config.Sous(Path.Combine("journal-partage", Id));

    /// <summary>Buckets réels de ce lecteur (vide en mode « tous les buckets »).</summary>
    [JsonIgnore] public List<string> BucketsConnus => Tous ? new() : ListeBuckets;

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
    /// <summary>Prévient quand un fichier est déjà ouvert ou modifié sur un autre PC.</summary>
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
