using System.Diagnostics;
using System.Net.Http.Headers;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace Cirrova;

/// <summary>Secrets saisis dans la fenêtre d'un lecteur. Vide = inchangé.</summary>
public sealed record SecretsCompte(string MotDePasse = "", string PhraseCle = "");

/// <summary>
/// Comptes des services autres que S3 (Google Drive, SFTP, Azure…). rclone garde chaque compte dans son propre fichier
/// chiffré, %APPDATA%\Cirrova\comptes\{id}.conf, car il doit y réécrire les jetons renouvelés. Le mot de passe de ce
/// fichier, tiré au hasard, est dans le Gestionnaire d'identification de Windows.
///
/// Le reste de l'appli attend « cnx:bucket/dossier/fichier ». Un compte ou un serveur n'a pas de bucket : le remote
/// « combine » de rclone le montre comme un seul bucket, Connexion.BucketUnique.
/// </summary>
public static class Comptes
{
    /// <summary>Nom du compte dans le fichier : Azure a des conteneurs, il sert donc directement de « cnx ».</summary>
    private static string Section(Connexion c) => c.AvecBuckets ? "cnx" : "base";

    /// <summary>Environnement d'un rclone qui utilise ce compte.</summary>
    public static void Preparer(ProcessStartInfo psi, Connexion c, string motDePasseFichier)
    {
        psi.Environment["RCLONE_CONFIG"] = c.FichierCompte;
        psi.Environment["RCLONE_CONFIG_PASS"] = motDePasseFichier;
        if (c.AvecBuckets) return;
        psi.Environment["RCLONE_CONFIG_CNX_TYPE"] = "combine";
        psi.Environment["RCLONE_CONFIG_CNX_UPSTREAMS"] = $"\"{Connexion.BucketUnique}=base:{c.Racine.Trim().Replace("\"", "\"\"")}\"";
    }

    public static string TypeRclone(Fournisseur f) => f switch
    {
        Fournisseur.Azure => "azureblob",
        Fournisseur.GoogleDrive => "drive",
        Fournisseur.Dropbox => "dropbox",
        Fournisseur.OneDrive => "onedrive",
        Fournisseur.Box => "box",
        Fournisseur.Sftp => "sftp",
        Fournisseur.Ftp => "ftp",
        Fournisseur.WebDav => "webdav",
        Fournisseur.Smb => "smb",
        _ => throw new ArgumentOutOfRangeException(nameof(f))
    };

    /// <summary>Réglages rclone du compte. Un secret vide n'y figure pas : rclone garde alors l'ancien.</summary>
    public static Dictionary<string, string> Parametres(Connexion c, SecretsCompte s)
    {
        var p = new Dictionary<string, string>();
        void Secret(string nom, string valeur) { if (valeur != "") p[nom] = valeur; }
        void Serveur()
        {
            p["host"] = c.Hote.Trim();
            p["port"] = c.Port > 0 ? c.Port.ToString() : "";
            p["user"] = c.Utilisateur.Trim();
        }
        switch (c.Fournisseur)
        {
            case Fournisseur.Azure:
                p["account"] = c.Utilisateur.Trim();
                p["directory_markers"] = "true";
                Secret("key", s.MotDePasse);
                break;
            case Fournisseur.GoogleDrive:
                p["client_id"] = c.Utilisateur.Trim();
                p["scope"] = "drive";
                p["export_formats"] = "url";   // un document Google apparaît comme un raccourci qui l'ouvre dans le navigateur
                Secret("client_secret", s.MotDePasse);
                break;
            case Fournisseur.OneDrive:
                p["config_type"] = "onedrive";
                break;
            case Fournisseur.Sftp:
                Serveur();
                p["shell_type"] = "none";      // fichiers seulement, aucune commande lancée sur le serveur
                p["key_file"] = c.FichierCle.Trim();
                if (c.FichierCle.Trim() == "") Secret("pass", s.MotDePasse);
                else { p["pass"] = ""; Secret("key_file_pass", s.PhraseCle); }
                // Secret saisi de nouveau : l'identité du serveur est relue elle aussi (serveur réinstallé).
                if (s != new SecretsCompte()) p["host_keys"] = "";
                break;
            case Fournisseur.Ftp:
                Serveur();
                p["explicit_tls"] = c.SecuriteFtp == "explicite" ? "true" : "false";
                p["tls"] = c.SecuriteFtp == "implicite" ? "true" : "false";
                Secret("pass", s.MotDePasse);
                break;
            case Fournisseur.WebDav:
                p["url"] = c.Hote.Trim();
                p["vendor"] = c.TypeWebDav;
                p["user"] = c.Utilisateur.Trim();
                Secret("pass", s.MotDePasse);
                break;
            case Fournisseur.Smb:
                Serveur();
                // « DOMAINE\utilisateur », comme dans Windows.
                var i = c.Utilisateur.IndexOf('\\');
                p["domain"] = i > 0 ? c.Utilisateur[..i].Trim() : "WORKGROUP";
                p["user"] = c.Utilisateur[(i + 1)..].Trim();
                Secret("pass", s.MotDePasse);
                break;
        }
        return p;
    }

    /// <summary>Mot de passe du fichier de ce compte, créé au premier appel.</summary>
    private static string MotDePasseFichier(Connexion c)
    {
        if (Identifiants.Lire(c.Cible) is { CleSecrete.Length: > 0 } deja) return deja.CleSecrete;
        var mdp = Convert.ToHexString(RandomNumberGenerator.GetBytes(32));
        Identifiants.Enregistrer(c.Cible, "compte", mdp);
        return mdp;
    }

    /// <summary>
    /// Crée le compte dans c.FichierCompte, ou le met à jour s'il y est déjà (nouveau = false). Pour Google Drive, Dropbox,
    /// OneDrive et Box, rclone ouvre le navigateur et cette méthode attend que l'utilisateur ait accepté.
    /// Rien ne passe par la ligne de commande, visible des autres programmes.
    /// </summary>
    public static async Task CreerAsync(Connexion c, SecretsCompte s, bool nouveau, CancellationToken arret = default)
    {
        var rclone = Prerequis.CheminRclone() ?? throw new InvalidOperationException("rclone est introuvable.");
        var mdp = MotDePasseFichier(c);
        if (nouveau) File.Delete(c.FichierCompte);
        var port = Montage.PortLibre();
        var mdpRc = Convert.ToHexString(RandomNumberGenerator.GetBytes(16));
        var psi = new ProcessStartInfo(rclone)
        {
            UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, RedirectStandardError = true
        };
        foreach (var a in new[] { "rcd", "--rc-addr", $"127.0.0.1:{port}" }) psi.ArgumentList.Add(a);
        psi.Environment["RCLONE_CONFIG"] = c.FichierCompte;
        psi.Environment["RCLONE_CONFIG_PASS"] = mdp;
        psi.Environment["RCLONE_RC_USER"] = "cko";
        psi.Environment["RCLONE_RC_PASS"] = mdpRc;
        using var p = Process.Start(psi) ?? throw new InvalidOperationException("Impossible de lancer rclone.");
        _ = p.StandardOutput.ReadToEndAsync(CancellationToken.None);
        var journal = p.StandardError.ReadToEndAsync(CancellationToken.None);
        try
        {
            using var http = new HttpClient { BaseAddress = new Uri($"http://127.0.0.1:{port}/"), Timeout = Timeout.InfiniteTimeSpan };
            http.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue("Basic", Convert.ToBase64String(Encoding.ASCII.GetBytes($"cko:{mdpRc}")));
            async Task Appeler(string commande, object corps)
            {
                using var r = await http.PostAsync(commande, new StringContent(JsonSerializer.Serialize(corps), Encoding.UTF8, "application/json"), arret);
                if (r.IsSuccessStatusCode) return;
                var texte = await r.Content.ReadAsStringAsync(arret);
                try { using var doc = JsonDocument.Parse(texte); texte = doc.RootElement.GetProperty("error").GetString() ?? texte; } catch (Exception e) when (e is JsonException or KeyNotFoundException) { }
                throw new InvalidOperationException(texte);
            }
            for (var i = 0; ; i++)
            {
                try { await Appeler("rc/noopauth", new { }); break; }
                catch (HttpRequestException) when (i < 60 && !p.HasExited) { await Task.Delay(250, arret); }
                catch (HttpRequestException) { throw new InvalidOperationException("rclone ne répond pas" + (p.HasExited ? $" : {await journal}" : ".")); }
            }
            // Sans cela, rclone écrirait un nouveau fichier en clair.
            await Appeler("config/unlock", new { configPassword = mdp });
            await Appeler(nouveau ? "config/create" : "config/update", new
            {
                name = Section(c), type = TypeRclone(c.Fournisseur), parameters = Parametres(c, s), opt = new { obscure = true }
            });
            if (!File.Exists(c.FichierCompte)) throw new InvalidOperationException("rclone n'a pas enregistré le compte.");
        }
        finally
        {
            try { p.Kill(); await p.WaitForExitAsync(CancellationToken.None); } catch (InvalidOperationException) { }
        }
    }

    /// <summary>
    /// Vérifie que le compte répond. Pour SFTP, l'identité du serveur est retenue à la première connexion ; ensuite, un
    /// serveur qui en présente une autre est refusé.
    /// </summary>
    public static async Task<(int Code, string Erreur)> TesterAsync(Connexion c, string cible)
    {
        var rclone = Prerequis.CheminRclone() ?? throw new InvalidOperationException("rclone est introuvable.");
        var psi = Rclone.Infos(rclone, c, new[] { "lsf", cible, "--max-depth", "1", "--low-level-retries", "1", "--retries", "1", "--contimeout", "15s", "--timeout", "30s" });
        if (c.Fournisseur == Fournisseur.Sftp && !await ServeurConnuAsync(rclone, c)) psi.Environment["RCLONE_SFTP_PIN_HOST_KEY"] = "true";
        using var p = Process.Start(psi)!;
        _ = p.StandardOutput.ReadToEndAsync();
        var erreur = p.StandardError.ReadToEndAsync();
        using var delai = new CancellationTokenSource(TimeSpan.FromSeconds(60));   // rclone insiste longtemps sur un service muet
        try { await p.WaitForExitAsync(delai.Token); }
        catch (OperationCanceledException) { p.Kill(); return (-1, "i/o timeout"); }
        return (p.ExitCode, (await erreur).Trim());
    }

    private static async Task<bool> ServeurConnuAsync(string rclone, Connexion c)
    {
        using var p = Process.Start(Rclone.Infos(rclone, c, new[] { "config", "show", Section(c) }))!;
        _ = p.StandardError.ReadToEndAsync();
        var texte = await p.StandardOutput.ReadToEndAsync();
        await p.WaitForExitAsync();
        return System.Text.RegularExpressions.Regex.IsMatch(texte, @"(?m)^host_keys[ \t]*=[ \t]*\S");
    }

    /// <summary>Efface le compte de ce PC. Rien n'est supprimé dans le cloud.</summary>
    public static void Supprimer(Connexion c)
    {
        try { File.Delete(c.FichierCompte); } catch (Exception e) when (e is IOException or UnauthorizedAccessException) { }
    }

    /// <summary>Erreurs courantes en français, ou null si celle-ci n'est pas connue.</summary>
    public static string? Traduire(string erreur)
    {
        bool A(params string[] mots) => mots.Any(m => erreur.Contains(m, StringComparison.OrdinalIgnoreCase));
        if (A("host key mismatch")) return "le serveur ne présente plus la même identité qu'à la première connexion. Si tu l'as réinstallé, saisis de nouveau le mot de passe pour l'accepter.";
        if (A("invalid_grant", "empty token", "token expired", "couldn't fetch token", "invalid_client")) return "la connexion au compte a expiré ou a été refusée : clique « Se connecter… ».";
        if (A("unable to authenticate", "530 ", "401 Unauthorized", "logon is invalid", "logon failure", "AuthenticationFailed", "bad username or authentication", "access_denied"))
            return "identifiant ou mot de passe refusé.";
        if (A("illegal base64")) return "clé du compte Azure incomplète.";
        if (A("certificate")) return "le certificat du serveur n'est pas valide.";
        if (A("bad network name", "share name cannot be found")) return "ce partage n'existe pas sur le serveur.";
        if (A("directory not found", "ContainerNotFound")) return "ce dossier est introuvable sur le service.";
        if (A("connection refused", "no such host", "dial tcp", "i/o timeout", "actively refused", "couldn't connect SSH")) return "serveur injoignable (adresse, port ou connexion Internet).";
        return null;
    }
}
