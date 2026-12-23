using System.Diagnostics;
using System.Net.Http.Headers;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace Cirrova;

/// <summary>Lance et pilote « rclone mount » qui crée le lecteur réseau via WinFsp.</summary>
public sealed class Montage : IDisposable
{
    /// <summary>Dossier interne du bucket (historique, verrous, fiches des appareils, mises à jour).</summary>
    public const string DossierInterne = ".cirrova";
    /// <summary>Ancien dossier interne (avant la 0.3), masqué lui aussi.</summary>
    public const string AncienDossierInterne = ".cloud-ovh";

    public static bool EstInterne(string relatif) =>
        relatif.StartsWith(DossierInterne + "/", StringComparison.Ordinal) || relatif.Contains("/" + DossierInterne + "/")
        || relatif.StartsWith(AncienDossierInterne + "/", StringComparison.Ordinal) || relatif.Contains("/" + AncienDossierInterne + "/");

    private Process? _rclone;
    private HttpClient? _rc;
    private string? _fichierJournal;
    private bool _arretDemande;
    private System.Threading.Timer? _minuteurIndex;
    private TimeSpan _periodeIndex;
    private int _indexEnCours;

    /// <summary>Heure de la dernière mise à jour complète de l'index des dossiers.</summary>
    public DateTime? DernierIndex { get; private set; }

    public event Action<string>? Arrete;   // message d'erreur ou vide si arrêt normal

    public bool Monte => _rclone is { HasExited: false };
    public string? FichierJournal => _fichierJournal;

    public Connexion? Connexion { get; private set; }

    public void Monter(Connexion cfg)
    {
        if (Monte) return;
        var rclone = Prerequis.CheminRclone() ?? throw new InvalidOperationException("rclone est introuvable.");
        if (!Prerequis.WinFspInstalle()) throw new InvalidOperationException("WinFsp n'est pas installé.");
        if (Lettres.Occupant(cfg.Lecteur[..1]) is { } occupant) throw new LettrePriseException(cfg.NomAffiche, cfg.Lecteur, occupant);

        var port = PortLibre();
        var motDePasseRc = Convert.ToHexString(RandomNumberGenerator.GetBytes(16));
        _fichierJournal = Path.Combine(cfg.DossierJournal, $"{DateTime.Now:yyyy-MM-dd_HHmmss}.log");

        var args = new List<string>
        {
            "mount", cfg.Chemin, cfg.Lecteur,
            "--network-mode",
            "--volname", cfg.NomVolume,
            "--vfs-cache-mode", "full",
            "--vfs-cache-max-size", $"{cfg.CacheMaxGo}G",
            "--vfs-cache-max-age", $"{cfg.CacheJours * 24}h",
            "--cache-dir", cfg.DossierCache,
            "--vfs-cache-min-free-space", "5G",   // ne remplit jamais le disque du cache : garde 5 Go libres
            // Index des dossiers : gardé en mémoire sans expiration, et remis à jour en arrière-plan
            // (RafraichirIndexAsync) au lieu d'être relu sur le cloud à chaque ouverture de dossier.
            // Les comptes (Google Drive…) annoncent eux-mêmes leurs changements. Un serveur n'annonce rien et ne sait pas
            // lister tous ses dossiers d'un coup : chaque dossier ouvert y est relu après ce délai.
            "--dir-cache-time", cfg.AvecBuckets ? "8760h" : cfg.ParNavigateur ? "1h" : $"{Math.Max(cfg.RafraichissementSecondes, 15)}s",
            "--fast-list",                 // index construit en quelques grosses requêtes (1 par 1000 fichiers)
            "--use-server-modtime",        // date du serveur : évite une requête par fichier pour sa date
            "--vfs-fast-fingerprint",
            // Un dossier vide existe dans le bucket sous la forme d'un objet « dossier/ » de 0 octet. Sans cette option,
            // rclone ne l'efface pas quand on supprime ou renomme le dossier : il revenait à la mise à jour de l'index.
            // Un nouveau dossier vide est aussi enregistré dans le bucket, donc visible sur les autres PC.
            "--s3-directory-markers",
            "--attr-timeout", "5s",
            "--vfs-write-back", "5s",
            // Rapidité des copies et des ouvertures (mémoire seulement, pas de disque en plus).
            "--transfers", "4",                   // 4 fichiers envoyés en même temps
            "--checkers", "16",
            "--s3-upload-concurrency", "8",       // gros fichiers : 8 morceaux envoyés en parallèle
            "--s3-chunk-size", "8M",
            "--buffer-size", "32M",
            "--vfs-read-ahead", "128M",           // lecture anticipée : vidéos et gros fichiers démarrent plus vite
            "--vfs-read-chunk-size", "32M",
            "--log-file", _fichierJournal,
            "--log-level", "INFO",
            "--use-json-log",
            "--rc", "--rc-addr", $"127.0.0.1:{port}",
            "--rc-user", "cko", "--rc-pass", motDePasseRc
        };

        if (cfg.ParNavigateur) args.AddRange(new[] { "--poll-interval", $"{Math.Max(cfg.RafraichissementSecondes, 15)}s" });

        // Masque le dossier interne de l'historique ; en mode multiple, ne montre que les buckets choisis.
        if (cfg.Tous || cfg.Multi)
        {
            args.AddRange(new[] { "--filter", $"- /*/{DossierInterne}/**", "--filter", $"- /*/{AncienDossierInterne}/**" });
            if (cfg.Multi)
            {
                foreach (var b in cfg.ListeBuckets) args.AddRange(new[] { "--filter", $"+ /{b}/**" });
                args.AddRange(new[] { "--filter", "- **" });
            }
        }
        else args.AddRange(new[] { "--filter", $"- /{DossierInterne}/**", "--filter", $"- /{AncienDossierInterne}/**" });

        try { Journal.NoterReglage(cfg, _fichierJournal); } catch (IOException) { }
        // Verrou entre PC : liste vide au départ, tenue à jour par GestionVerrous. Le rclone officiel l'ignore.
        var blocages = GestionVerrous.FichierBlocages(cfg);
        try { File.Delete(blocages); } catch (IOException) { }
        ProcessStartInfo Infos(string exe)
        {
            var p = Rclone.Infos(exe, cfg, args);
            p.Environment["CIRROVA_VERROUS"] = blocages;
            return p;
        }

        var psi = Infos(rclone);
        _arretDemande = false;
        Connexion = cfg;
        try { _rclone = Process.Start(psi); }
        catch (System.ComponentModel.Win32Exception e) when (rclone == RcloneCorrige.Chemin())
        {
            // Antivirus ou règle Windows : le rclone officiel prend le relais s'il est installé.
            RcloneCorrige.Ecarter(e.Message);
            rclone = Prerequis.CheminRclone() ?? throw new InvalidOperationException(
                $"Windows refuse de lancer le rclone de Cirrova ({e.Message}). Autorise-le dans ton antivirus, puis redémarre Cirrova.");
            _rclone = Process.Start(Infos(rclone));
        }
        if (_rclone == null) throw new InvalidOperationException("Impossible de lancer rclone.");
        _rclone.EnableRaisingEvents = true;
        _rclone.Exited += (_, _) =>
        {
            var code = _rclone?.ExitCode ?? 0;
            Arrete?.Invoke(_arretDemande || code == 0 ? "" : $"{cfg.NomAffiche} : rclone s'est arrêté (code {code}). Voir l'historique pour le détail.");
        };

        _rc = new HttpClient { BaseAddress = new Uri($"http://127.0.0.1:{port}/"), Timeout = Timeout.InfiniteTimeSpan };
        _rc.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue("Basic",
            Convert.ToBase64String(Encoding.ASCII.GetBytes($"cko:{motDePasseRc}")));

        // Construit l'index dès que rclone répond (essai toutes les 2 s), puis le rafraîchit
        // à la fréquence « Voir les autres PC sous », sans jamais bloquer l'Explorateur.
        DernierIndex = null;
        _periodeIndex = TimeSpan.FromSeconds(Math.Max(cfg.RafraichissementSecondes, 15));
        _minuteurIndex?.Dispose();
        _minuteurIndex = new System.Threading.Timer(_ => _ = RafraichirIndexAsync(), null,
            TimeSpan.FromSeconds(2), TimeSpan.FromSeconds(2));
    }

    public async Task DemonterAsync()
    {
        if (!Monte) return;
        _arretDemande = true;
        _minuteurIndex?.Dispose();
        _minuteurIndex = null;
        try { await AppelRcAsync("core/quit"); } catch { /* repli ci-dessous */ }
        if (_rclone != null && !_rclone.WaitForExit(15000))
        {
            try { _rclone.Kill(); } catch { }
        }
    }

    /// <summary>Relit tout de suite l'index complet : les changements des autres PC apparaissent.</summary>
    public async Task ForcerSynchroAsync()
    {
        // Attend la fin d'une mise à jour déjà en cours, puis en relance une.
        for (var i = 0; i < 1200 && Volatile.Read(ref _indexEnCours) == 1; i++) await Task.Delay(500);
        if (Connexion is { AvecBuckets: false }) await AppelRcAsync("vfs/forget");
        if (!await RafraichirIndexAsync()) throw new InvalidOperationException("rclone ne répond pas");
    }

    /// <summary>
    /// Relit l'arborescence du cloud en arrière-plan et met à jour l'index : tout pour les clouds à buckets (liste récursive),
    /// seulement le premier dossier pour les autres (voir --dir-cache-time).
    /// </summary>
    private async Task<bool> RafraichirIndexAsync()
    {
        if (!Monte || Interlocked.Exchange(ref _indexEnCours, 1) == 1) return false;
        try
        {
            var rep = await AppelRcAsync("vfs/refresh", Connexion is { AvecBuckets: false } ? "{}" : "{\"recursive\":\"true\"}", TimeSpan.FromMinutes(30));
            using (var doc = JsonDocument.Parse(rep))
                if (doc.RootElement.TryGetProperty("result", out var res))
                    foreach (var p in res.EnumerateObject())
                        if (p.Value.GetString() != "OK") return false;   // liste refusée : réessai au prochain tour
            var premier = DernierIndex == null;
            DernierIndex = DateTime.Now;
            if (premier) _minuteurIndex?.Change(_periodeIndex, _periodeIndex);
            return true;
        }
        catch { return false; }   // rclone pas encore prêt ou cloud injoignable : on réessaie au prochain tour
        finally { Interlocked.Exchange(ref _indexEnCours, 0); }
    }

    /// <summary>Nombre d'envois en cours et en attente.</summary>
    public async Task<(int EnCours, int EnAttente)?> EnvoisAsync()
    {
        if (!Monte) return null;
        try
        {
            using var doc = JsonDocument.Parse(await AppelRcAsync("vfs/stats"));
            if (doc.RootElement.TryGetProperty("diskCache", out var dc))
                return (dc.GetProperty("uploadsInProgress").GetInt32(), dc.GetProperty("uploadsQueued").GetInt32());
        }
        catch { }
        return null;
    }

    public async Task<string> AppelRcAsync(string commande, string corps = "{}", TimeSpan? delai = null)
    {
        if (_rc == null) return "{}";
        using var cts = new CancellationTokenSource(delai ?? TimeSpan.FromSeconds(10));
        using var r = await _rc.PostAsync(commande, new StringContent(corps, Encoding.UTF8, "application/json"), cts.Token);
        r.EnsureSuccessStatusCode();
        return await r.Content.ReadAsStringAsync();
    }

    /// <summary>Nombre de fichiers du cache pas encore envoyés au cloud (repris au prochain montage).</summary>
    public static int FichiersEnAttente(string dossierCache)
    {
        var n = 0;
        try
        {
            foreach (var f in Recuperation.RacinesMeta(dossierCache).SelectMany(r => Directory.EnumerateFiles(r, "*", SearchOption.AllDirectories)))
            {
                if (SuiviCache.EstTemporaire(Path.GetFileName(f))) continue;
                try { if (System.Text.RegularExpressions.Regex.IsMatch(File.ReadAllText(f), "\"Dirty\"\\s*:\\s*true")) n++; }
                catch (IOException) { }
            }
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException) { }
        return n;
    }

    internal static int PortLibre()
    {
        var l = new System.Net.Sockets.TcpListener(System.Net.IPAddress.Loopback, 0);
        l.Start();
        var port = ((System.Net.IPEndPoint)l.LocalEndpoint).Port;
        l.Stop();
        return port;
    }

    public void Dispose()
    {
        _minuteurIndex?.Dispose();
        _rc?.Dispose();
        _rclone?.Dispose();
    }
}

/// <summary>Lancement de rclone avec le remote « cnx » défini par variables d'environnement (aucun rclone.conf).</summary>
public static class Rclone
{
    public static ProcessStartInfo Infos(string rclone, Connexion cfg, IEnumerable<string> args)
    {
        var cles = Identifiants.Lire(cfg.Cible) ?? throw new InvalidOperationException($"{cfg.NomAffiche} : clés introuvables, modifie ce lecteur dans « Gérer les lecteurs ».");
        var psi = new ProcessStartInfo(rclone)
        {
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true
        };
        foreach (var a in args) psi.ArgumentList.Add(a);
        // Ne garde pas le fichier du cache ouvert 5 s après une lecture : c'est ce qui faisait échouer les
        // enregistrements par renommage (fichier vidé à 0 octet). Passé par variable d'environnement, car un
        // rclone officiel antérieur à la 1.74 refuserait l'option et ne monterait plus le lecteur.
        psi.Environment["RCLONE_VFS_HANDLE_CACHING"] = "0s";
        if (!cfg.EstS3)
        {
            Comptes.Preparer(psi, cfg, cles.CleSecrete);
            return psi;
        }
        psi.Environment["RCLONE_CONFIG_CNX_TYPE"] = "s3";
        psi.Environment["RCLONE_CONFIG_CNX_PROVIDER"] = cfg.FournisseurRclone;
        psi.Environment["RCLONE_CONFIG_CNX_ENDPOINT"] = cfg.Endpoint;
        if (!string.IsNullOrEmpty(cfg.RegionRclone)) psi.Environment["RCLONE_CONFIG_CNX_REGION"] = cfg.RegionRclone;
        psi.Environment["RCLONE_CONFIG_CNX_ACCESS_KEY_ID"] = cles.CleAcces;
        psi.Environment["RCLONE_CONFIG_CNX_SECRET_ACCESS_KEY"] = cles.CleSecrete;
        return psi;
    }

    public static async Task<(int Code, string Sortie, string Erreur)> ExecuterAvecSortieAsync(Connexion cfg, params string[] args)
    {
        var rclone = Prerequis.CheminRclone() ?? throw new InvalidOperationException("rclone est introuvable.");
        using var p = Process.Start(Infos(rclone, cfg, args))!;
        var sortie = p.StandardOutput.ReadToEndAsync();
        var erreur = p.StandardError.ReadToEndAsync();
        await p.WaitForExitAsync();
        return (p.ExitCode, await sortie, (await erreur).Trim());
    }

    /// <summary>Lance une commande rclone courte et renvoie (code, sortie d'erreur).</summary>
    public static async Task<(int Code, string Erreur)> ExecuterAsync(Connexion cfg, params string[] args)
    {
        var rclone = Prerequis.CheminRclone() ?? throw new InvalidOperationException("rclone est introuvable.");
        using var p = Process.Start(Infos(rclone, cfg, args))!;
        var sortie = p.StandardOutput.ReadToEndAsync();
        var erreur = p.StandardError.ReadToEndAsync();
        await p.WaitForExitAsync();
        await sortie;
        return (p.ExitCode, (await erreur).Trim());
    }

    /// <summary>
    /// Comme ExecuterAsync, pour écrire à « destination » (cnx:bucket/dossier/…). Sur un OneDrive personnel, rclone échoue si le
    /// premier dossier du chemin n'existe pas, au lieu de le créer : on le crée, puis on recommence.
    /// </summary>
    public static async Task<(int Code, string Erreur)> EcrireAsync(Connexion cfg, string destination, params string[] args)
    {
        var res = await ExecuterAsync(cfg, args);
        var parties = destination.Split('/');
        if (res.Code == 0 || parties.Length < 3 || !res.Erreur.Contains("directory not found", StringComparison.OrdinalIgnoreCase)) return res;
        await ExecuterAsync(cfg, "mkdir", $"{parties[0]}/{parties[1]}", "--retries", "1");   // un autre appareil a pu le créer entre-temps
        return await ExecuterAsync(cfg, args);
    }
}
