// Un « PC » du test de partage (voir tester.sh) : le vrai code de Cirrova, un vrai rclone, un cloud S3 local.
// Le cache est rempli par un vrai rclone, lancé par tester.sh.
//   Pc publier BUCKET FICHIER…          écrit un journal comme rclone, puis se signale aux autres avec ses fichiers utilisés
//   Pc recuperer BUCKET                 envoie les fichiers oubliés dans un ancien dossier du cache
//   Pc premier BUCKET                   garde ses fichiers ouverts 31 s, puis affiche ce qui est bloqué ici
//   Pc lire BUCKET                      affiche ce que ce PC voit des autres
using Cirrova;

var c = new Connexion { Id = "lecteur1", Bucket = args[1], Fournisseur = Fournisseur.AutreS3, EndpointPerso = "http://127.0.0.1:5588" };
var suivi = new SuiviCache(c);
var verrous = new GestionVerrous(c, suivi);
void Bloques()
{
    var f = GestionVerrous.FichierBlocages(c);
    if (File.Exists(f)) foreach (var l in File.ReadAllLines(f)) Console.WriteLine($"BLOQUE {l[(l.IndexOf('\t') + 1)..]}");
}
void Erreur(string quoi, string? e) { if (e != null) Console.WriteLine($"ERREUR {quoi} {e}"); }

if (args[0] == "publier")
{
    var lignes = new List<string> { Ligne("", "Mounting on \"S:\"") };
    foreach (var f in args.Skip(2))
    {
        lignes.Add(Ligne(f, "Copied (new)"));
    }
    var journal = Path.Combine(c.DossierJournal, $"{DateTime.Now:yyyy-MM-dd_HHmmss}.log");
    File.WriteAllLines(journal, lignes);
    if (Environment.GetEnvironmentVariable("SANS_REGLAGE") == null) Journal.NoterReglage(c, journal);
    suivi.Scanner();
    await verrous.TourAsync(true);
    await Presence.PublierAsync(c);
    Erreur("journal", await Journal.PublierAsync(c));
}
else if (args[0] == "recuperer")
{
    var (envoyes, echecs) = await Recuperation.TourAsync(c);
    foreach (var e in envoyes) Console.WriteLine($"ENVOYE {e}");
    foreach (var e in echecs) Console.WriteLine($"ECHEC {e}");
}
else if (args[0] == "premier")
{
    suivi.Scanner();
    await verrous.TourAsync(true);
    await Task.Delay(TimeSpan.FromSeconds(31));   // une lecture des verrous toutes les 30 s
    await verrous.TourAsync(true);
    foreach (var v in verrous.Autres) Console.WriteLine($"VERROU {v.PC} {v.Fichier}");
    Bloques();
}
else
{
    await verrous.TourAsync(true);
    foreach (var v in verrous.Autres) Console.WriteLine($"VERROU {v.PC} {v.Fichier}");
    Bloques();
    var (pcs, erreur) = await Presence.LireAsync(c);
    foreach (var p in pcs) Console.WriteLine($"PC {p.PC} {p.Version}");
    Erreur("pc", erreur);
    Erreur("historique", await Journal.RecupererTousAsync(c));
    foreach (var e in await Journal.LireAsync(c, true, 7)) Console.WriteLine($"HISTORIQUE {e.PC} {e.Action} {e.Fichier}".TrimEnd());
}
Erreur("fiche", Presence.DerniereErreur(c));
Erreur("verrou", verrous.DerniereErreur);

static string Ligne(string objet, string msg) => System.Text.Json.JsonSerializer.Serialize(new { time = DateTime.Now, level = "info", msg, @object = objet });

namespace Cirrova
{
    // Ce qui n'existe que sous Windows.
    public static class Identifiants { public static (string CleAcces, string CleSecrete)? Lire(string cible) => ("essai", "essai"); }
    public static class Prerequis
    {
        public static string? CheminRclone() => Environment.GetEnvironmentVariable("RCLONE_ESSAI");
        public static bool WinFspInstalle() => false;
    }
    public static class RcloneCorrige { public static string? Chemin() => Environment.GetEnvironmentVariable("RCLONE_CORRIGE"); public static void Ecarter(string raison) { } }
}
