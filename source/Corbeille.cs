using System.Text.Json;

namespace Cirrova;

/// <summary>Un fichier supprimé dont le versioning du bucket garde encore au moins une version.</summary>
public sealed record FichierSupprime(string Dossier, string Nom, DateTime? SupprimeLe, VersionFichier ARestaurer, int NbVersions)
{
    /// <summary>Chemin dans le cloud : « bucket/dossier/fichier ».</summary>
    public string Distant => $"{Dossier}/{Nom}";
}

/// <summary>
/// Corbeille cloud : retrouve les fichiers supprimés grâce au versioning S3 (OVH, Storj, autre S3).
/// Une suppression ne fait que cacher le fichier derrière un « marqueur de suppression » ; ses versions
/// restent dans le bucket tant que la règle de cycle de vie ne les efface pas.
/// </summary>
public static class Corbeille
{
    /// <summary>État du versioning d'un bucket : « Enabled », « Suspended » ou vide (jamais activé).</summary>
    public static async Task<string> VersioningAsync(Connexion c, string bucket)
    {
        var (code, sortie, erreur) = await Rclone.ExecuterAvecSortieAsync(c, "backend", "versioning", $"cnx:{bucket}");
        if (code != 0) throw new InvalidOperationException(Traduire(erreur));
        return sortie.Trim().Trim('"');
    }

    public static async Task ActiverVersioningAsync(Connexion c, string bucket)
    {
        var (code, _, erreur) = await Rclone.ExecuterAvecSortieAsync(c, "backend", "versioning", $"cnx:{bucket}", "Enabled");
        if (code != 0) throw new InvalidOperationException(Traduire(erreur));
    }

    /// <summary>Buckets du lecteur (en mode « tous les buckets », la liste du compte).</summary>
    public static async Task<List<string>> BucketsAsync(Connexion c)
    {
        if (!c.Tous) return c.ListeBuckets;
        var (code, sortie, erreur) = await Rclone.ExecuterAvecSortieAsync(c, "lsjson", "--dirs-only", "--no-mimetype",
            "--retries", "2", "--low-level-retries", "3", "cnx:");
        if (code != 0) throw new InvalidOperationException(Traduire(erreur));
        using var doc = JsonDocument.Parse(string.IsNullOrWhiteSpace(sortie) ? "[]" : sortie);
        return doc.RootElement.EnumerateArray().Select(e => e.GetProperty("Name").GetString() ?? "").Where(n => n != "").ToList();
    }

    /// <summary>Liste les fichiers supprimés d'un bucket (parcours complet des versions).</summary>
    public static async Task<List<FichierSupprime>> ListerAsync(Connexion c, string bucket)
    {
        var args = new List<string>
        {
            "lsjson", "-R", "--s3-versions", "--s3-version-deleted", "--files-only", "--no-mimetype",
            "--use-server-modtime", "--fast-list", "--exclude", $"/{Montage.DossierInterne}/**", "--exclude", $"/{Montage.AncienDossierInterne}/**", $"cnx:{bucket}"
        };
        var (code, sortie, erreur) = await Rclone.ExecuterAvecSortieAsync(c, args.ToArray());
        if (code != 0 && erreur.Contains("s3-version-deleted", StringComparison.OrdinalIgnoreCase))
        {
            // rclone trop ancien : sans les marqueurs de suppression (date de suppression inconnue).
            args.Remove("--s3-version-deleted");
            (code, sortie, erreur) = await Rclone.ExecuterAvecSortieAsync(c, args.ToArray());
        }
        if (code != 0) throw new InvalidOperationException(Traduire(erreur));

        var actuels = new HashSet<string>(StringComparer.Ordinal);
        var versions = new Dictionary<string, List<VersionFichier>>(StringComparer.Ordinal);
        using (var doc = JsonDocument.Parse(string.IsNullOrWhiteSpace(sortie) ? "[]" : sortie))
            foreach (var e in doc.RootElement.EnumerateArray())
            {
                var chemin = e.GetProperty("Path").GetString() ?? "";
                var taille = e.TryGetProperty("Size", out var s) ? s.GetInt64() : 0;
                var i = chemin.LastIndexOf('/');
                var dossier = i >= 0 ? chemin[..i] : "";
                var nom = chemin[(i + 1)..];
                if (Versions.SansVersion(nom) is { } v)
                {
                    if (v.Nom == "") continue;   // objet « dossier/ » qui représente un dossier, pas un fichier
                    var cle = dossier == "" ? v.Nom : $"{dossier}/{v.Nom}";
                    if (!versions.TryGetValue(cle, out var l)) versions[cle] = l = new();
                    l.Add(new VersionFichier(nom, v.Date.ToLocalTime(), taille, false));
                }
                else actuels.Add(chemin);
            }

        var res = new List<FichierSupprime>();
        foreach (var (chemin, liste) in versions)
        {
            if (actuels.Contains(chemin)) continue;
            liste.Sort((a, b) => b.Date.CompareTo(a.Date));
            // Le plus récent, s'il est vide et suivi d'autres versions, est le marqueur de suppression.
            DateTime? supprime = null;
            var restaurables = liste;
            if (liste.Count > 1 && liste[0].Taille == 0)
            {
                supprime = liste[0].Date;
                restaurables = liste.Skip(1).ToList();
            }
            var i = chemin.LastIndexOf('/');
            res.Add(new FichierSupprime(i >= 0 ? $"{bucket}/{chemin[..i]}" : bucket, chemin[(i + 1)..], supprime,
                restaurables[0], restaurables.Count));
        }
        return res.OrderByDescending(f => f.SupprimeLe ?? f.ARestaurer.Date).ToList();
    }

    /// <summary>
    /// Remet le fichier à son emplacement d'origine. Passe par le lecteur s'il est monté
    /// (l'Explorateur le voit tout de suite), sinon copie directement dans le cloud.
    /// </summary>
    public static async Task RestaurerAsync(Connexion c, FichierSupprime f, bool lecteurMonte)
    {
        var chemin = lecteurMonte ? c.CheminLecteur(f.Distant) : null;
        if (chemin != null && Directory.Exists(c.Lecteur + "\\"))
        {
            if (File.Exists(chemin))
                throw new InvalidOperationException("Un fichier du même nom existe déjà à cet endroit. Utilise « Enregistrer une copie… ».");
            var temp = Versions.DossierTemporaire();
            try
            {
                var local = Path.Combine(temp, f.Nom);
                await Versions.TelechargerAsync(c, f.Dossier, f.ARestaurer, local);
                Directory.CreateDirectory(Path.GetDirectoryName(chemin)!);
                await Task.Run(() => File.Copy(local, chemin));
            }
            finally { try { Directory.Delete(temp, true); } catch { } }
            return;
        }
        var (code, erreur) = await Rclone.ExecuterAsync(c, "copyto", "--s3-versions",
            $"cnx:{f.Dossier}/{f.ARestaurer.NomDistant}", $"cnx:{f.Distant}");
        if (code != 0) throw new InvalidOperationException(Traduire(erreur));
    }

    private static string Traduire(string erreur)
    {
        if (erreur.Contains("AccessDenied", StringComparison.OrdinalIgnoreCase) || erreur.Contains("403"))
            return "Accès refusé : les clés de ce lecteur n'ont pas le droit de lire les versions.";
        if (erreur.Contains("NotImplemented", StringComparison.OrdinalIgnoreCase))
            return "Ce fournisseur ne gère pas le versioning par cette commande.";
        var l = erreur.Split('\n', StringSplitOptions.RemoveEmptyEntries).LastOrDefault() ?? "";
        return string.IsNullOrWhiteSpace(l) ? "rclone a échoué." : l.Trim();
    }
}
