using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using Cirrova;

var echecs = 0;
void Verifie(string nom, bool ok) { if (!ok) echecs++; Console.WriteLine((ok ? "ok      " : "ÉCHEC   ") + nom); }
bool Refuse(Action a) { try { a(); return false; } catch (InvalidOperationException) { return true; } }

// ---------- Plages horaires (le 21/12/2026 est un lundi) ----------
DateTime Le(int jour, int h, int m = 0) => new(2026, 12, jour, h, m, 0);
var tous = Enum.GetValues<DayOfWeek>().ToList();
ReglageMaj Regle(List<DayOfWeek> jours, params (string, string)[] plages) => new()
    { PlagesSeulement = true, Jours = jours, Plages = plages.Select(p => new PlageHoraire { Debut = p.Item1, Fin = p.Item2 }).ToList() };

Verifie("à tout moment par défaut", new ReglageMaj().Autorise(Le(21, 15)));
Verifie("désactivées : jamais", !new ReglageMaj { Actives = false }.Autorise(Le(21, 15)));
var midi = Regle(tous, ("12:00", "14:00"));
Verifie("plage : début compris", midi.Autorise(Le(21, 12)));
Verifie("plage : fin exclue", !midi.Autorise(Le(21, 14)));
Verifie("plage : avant", !midi.Autorise(Le(21, 11, 59)));
midi.Actives = false;
Verifie("désactivées même dans la plage", !midi.Autorise(Le(21, 13)));
var deux = Regle(tous, ("12:00", "13:00"), ("20:00", "21:00"));
Verifie("plusieurs plages", deux.Autorise(Le(21, 12, 30)) && deux.Autorise(Le(21, 20, 30)) && !deux.Autorise(Le(21, 16)));
var nuit = Regle(new() { DayOfWeek.Saturday }, ("22:00", "06:00"));
Verifie("nuit : samedi soir", nuit.Autorise(Le(26, 23)));
Verifie("nuit : dimanche matin", nuit.Autorise(Le(27, 5, 59)));
Verifie("nuit : pas samedi matin", !nuit.Autorise(Le(26, 5)));
Verifie("nuit : pas dimanche soir", !nuit.Autorise(Le(27, 23)));
Verifie("même heure : 24 heures", Regle(tous, ("08:00", "08:00")).Autorise(Le(21, 3)));
Verifie("aucune plage : jamais", !Regle(tous).Autorise(Le(21, 12)));
var relu = JsonSerializer.Deserialize<ReglageMaj>(JsonSerializer.Serialize(nuit))!;
Verifie("réglage enregistré puis relu", relu.Autorise(Le(26, 23)) && !relu.Autorise(Le(27, 23)));

// ---------- Lettres de lecteur ----------
var prises = new HashSet<string> { "C", "D", "F", "G", "H", "S", "T", "U" };
var libres = Lettres.Libres(prises);
Verifie("lettres : aucune lettre prise proposée", !libres.Any(prises.Contains) && libres.Count == 16 && libres[0] == "E");
Verifie("lettres : la suivante par défaut", Lettres.Choisir(libres, "S") == "V");
Verifie("lettres : le lecteur modifié garde la sienne", Lettres.Libres(prises, "S").Contains("S") && Lettres.Choisir(Lettres.Libres(prises, "S"), "S") == "S");
Verifie("lettres : rien après, la dernière avant", Lettres.Choisir(new[] { "E", "I" }, "S") == "I");
Verifie("lettres : plus aucune libre", Lettres.Choisir(Array.Empty<string>(), "S") == null);

// ---------- État des appareils ----------
var maintenant = new DateTime(2026, 1, 1, 12, 0, 0);
Verifie("appareil : deux passages espacés de 5 minutes ne suffisent pas", EtatAppareil.De(false, maintenant.AddMinutes(-11), maintenant) == (0, "En ligne"));
Verifie("appareil : horloge en avance", EtatAppareil.De(false, maintenant.AddMinutes(3), maintenant) == (0, "En ligne"));
Verifie("appareil : PC éteint", EtatAppareil.De(false, maintenant.AddMinutes(-125), maintenant) == (2, "Hors ligne depuis 9 h 55"));
Verifie("appareil : éteint hier, l'année d'avant", EtatAppareil.De(false, maintenant.AddDays(-1), maintenant) == (2, "Hors ligne depuis hier à 12 h 00"));
Verifie("appareil : éteint depuis plus longtemps", EtatAppareil.De(false, maintenant.AddDays(-2), maintenant) == (2, "Hors ligne depuis le 30/12/2025 à 12 h 00"));
Verifie("appareil : téléphone", EtatAppareil.De(true, maintenant.AddMinutes(-125), maintenant) == (1, "Pas utilisé depuis 9 h 55"));

// ---------- Annonce signée ----------
using var cle = ECDsa.Create(ECCurve.NamedCurves.nistP256);
var publique = cle.ExportSubjectPublicKeyInfoPem();
string Signer(string annonce, ECDsa avec) => JsonSerializer.Serialize(new MiseAJour.AnnonceSignee(annonce,
    Convert.ToBase64String(avec.SignData(Encoding.UTF8.GetBytes(annonce), HashAlgorithmName.SHA256, DSASignatureFormat.Rfc3279DerSequence))));
string Annonce(string fichier) => JsonSerializer.Serialize(new MiseAJour.Annonce("0.4.1", fichier, new string('a', 64), 1, DateTime.UtcNow));
var bonne = Signer(Annonce("Cirrova-Installateur-0.4.1.exe"), cle);
Verifie("bonne signature acceptée", MiseAJour.Verifier(bonne, publique).Version == "0.4.1");
Verifie("contenu modifié refusé", Refuse(() => MiseAJour.Verifier(bonne.Replace("0.4.1", "0.4.2"), publique)));
using var autre = ECDsa.Create(ECCurve.NamedCurves.nistP256);
Verifie("autre clé refusée", Refuse(() => MiseAJour.Verifier(Signer(Annonce("x.exe"), autre), publique)));
Verifie("chemin piégé refusé", Refuse(() => MiseAJour.Verifier(Signer(Annonce("../x.exe"), cle), publique)));
Verifie("page illisible refusée", Refuse(() => MiseAJour.Verifier("<html>", publique)) && Refuse(() => MiseAJour.Verifier("{}", publique)));
// Annonce fabriquée par outils/annonce.py (openssl), si elle est fournie : annonce puis clé publique.
if (args.Length == 2)
    Verifie("annonce de outils/annonce.py acceptée", MiseAJour.Verifier(File.ReadAllText(args[0]), File.ReadAllText(args[1])).Version == "9.9.9");

Console.WriteLine(echecs == 0 ? "Tout est bon." : $"{echecs} échec(s).");
return echecs == 0 ? 0 : 1;

namespace Cirrova { public static class Presence { public static string VersionAppli => "0.4.0"; } }
