namespace Cirrova;

/// <summary>Commandes appelées par l'installateur et le désinstallateur (elles n'ouvrent pas l'appli).</summary>
public static class Installation
{
    /// <summary>L'installateur signale cet événement pour demander à l'appli de se fermer proprement.</summary>
    public const string EvenementQuitter = "Cirrova-demande-quitter";

    /// <summary>Une deuxième copie de l'appli signale cet événement à la première, puis se ferme.</summary>
    public const string EvenementDejaLance = "Cirrova-deja-lance";

    /// <summary>
    /// --preparer-admin : partie qui demande les droits administrateur, une seule fois.
    /// Installe WinFsp s'il manque (source officielle, empreinte vérifiée) et retire les copies d'avant
    /// l'installateur (dans Program Files).
    /// </summary>
    public static int PreparerAdmin()
    {
        var erreur = Prerequis.WinFspInstalle() ? null : Prerequis.WinFspDirectAsync().GetAwaiter().GetResult();
        // Le sous-dossier « Icones » reste en place : l'Explorateur s'en sert.
        var programmes = Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles);
        var menu = Environment.GetFolderPath(Environment.SpecialFolder.CommonPrograms);
        foreach (var f in new[]
                 {
                     Path.Combine(programmes, Appli.Nom, Appli.Nom + ".exe"),
                     Path.Combine(menu, Appli.Nom + ".lnk")
                 })
            try { File.Delete(f); } catch (Exception e) when (e is IOException or UnauthorizedAccessException) { }
        return erreur == null ? 0 : 1;
    }

    /// <summary>--desinstaller [effacer] : retire les traces dans le registre et, sur demande, les réglages et les clés.</summary>
    public static int Desinstaller(bool effacer)
    {
        Demarrage.Appliquer(false);
        MenuExplorateur.Appliquer(new Config());
        EtatExplorateur.Effacer();
        MiseAJour.NettoyerTelechargements();
        if (EtatExplorateur.Activees()) EtatExplorateur.ChangerEnAdmin(false);
        if (!effacer) return 0;

        var cfg = Config.Charger();
        // Des fichiers pas encore envoyés n'existent que dans le cache : on ne touche à rien.
        if (cfg.Connexions.Any(c => Montage.FichiersEnAttente(c.CheminCache) > 0)) return 3;
        foreach (var c in cfg.Connexions)
        {
            try { Identifiants.Supprimer(c.Cible); } catch { }
            try { if (Directory.Exists(c.CheminCache)) Directory.Delete(c.CheminCache, true); } catch { }
        }
        try { Directory.Delete(Config.Dossier, true); } catch { }
        return 0;
    }
}
