// Un « PC » du test de partage (voir tester.sh) : le vrai code de Cirrova, un vrai rclone, un cloud S3 local.
// Le cache est rempli par un vrai rclone, lancé par tester.sh.
//   Pc publier BUCKET FICHIER…          écrit un journal comme rclone, puis se signale aux autres avec ses fichiers utilisés
//   Pc recuperer BUCKET                 envoie les fichiers oubliés dans un ancien dossier du cache
//   Pc premier BUCKET                   garde ses fichiers ouverts 31 s, puis affiche ce qui est bloqué ici
//   Pc lire BUCKET                      affiche ce que ce PC voit des autres
//   Pc compte BUCKET [SECRET [PHRASE]]  crée le compte d'un service autre que S3, ou le met à jour s'il existe, puis le teste
// CONNEXION (JSON, facultatif) remplace le cloud S3 d'essai : voir tests/comptes.
using Cirrova;

var json = new System.Text.Json.JsonSerializerOptions { Converters = { new System.Text.Json.Serialization.JsonStringEnumConverter() } };
var c = Environment.GetEnvironmentVariable("CONNEXION") is { Length: > 0 } service ? System.Text.Json.JsonSerializer.Deserialize<Connexion>(service, json)!
    : new Connexion { Fournisseur = Fournisseur.AutreS3, EndpointPerso = "http://127.0.0.1:5588" };
(c.Id, c.Bucket) = ("lecteur1", args[1]);
if (args[0] == "compte")
{
    try { await Comptes.CreerAsync(c, new SecretsCompte(args.ElementAtOrDefault(2) ?? "", args.ElementAtOrDefault(3) ?? ""), !File.Exists(c.FichierCompte)); }
    catch (InvalidOperationException e) { Console.WriteLine($"REFUS {e.Message}"); return; }
    if (c.ParNavigateur && Environment.GetEnvironmentVariable("FAUX_INTERNET") == null) { Console.WriteLine("JETON"); return; }   // le vrai service n'est pas joignable pendant les essais
    var (code, erreur) = await Comptes.TesterAsync(c, c.Chemin);
    Console.WriteLine(code == 0 ? "CONNECTE" : $"ECHEC {Comptes.Traduire(erreur) ?? erreur}");
    return;
}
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
    public static class Identifiants
    {
        public static (string CleAcces, string CleSecrete)? Lire(string cible) => ("essai", "essai");
        public static void Enregistrer(string cible, string cleAcces, string cleSecrete) { }
    }
    public static class Prerequis
    {
        public static string? CheminRclone() => Environment.GetEnvironmentVariable("RCLONE_ESSAI");
        public static bool WinFspInstalle() => false;
    }
    public static class RcloneCorrige { public static string? Chemin() => Environment.GetEnvironmentVariable("RCLONE_CORRIGE"); public static void Ecarter(string raison) { } }
}
