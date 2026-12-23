namespace Cirrova;

internal static class Program
{
    [STAThread]
    private static void Main()
    {
        // Filet de sécurité : une erreur dans une fenêtre est notée dans erreurs.log et expliquée,
        // au lieu de la fenêtre .NET « exception non gérée » qui propose de tout quitter.
        Application.SetUnhandledExceptionMode(UnhandledExceptionMode.CatchException);
        Application.ThreadException += (_, e) => Signaler(e.Exception);
        AppDomain.CurrentDomain.UnhandledException += (_, e) => { if (e.ExceptionObject is Exception ex) Noter(ex); };

        var args = Environment.GetCommandLineArgs();

        // Clic droit « Anciennes versions » dans l'Explorateur : fenêtre seule, même si l'appli tourne déjà.
        if (args.Length >= 3 && args[1] == "--versions")
        {
            ApplicationConfiguration.Initialize();
            var f = VersionsForm.Pour(Config.Charger(), args[2]);
            if (f != null) Application.Run(f);
            return;
        }

        // Icônes d'état : lancé en administrateur par l'appli elle-même.
        if (args.Length >= 3 && args[1] == "--icones")
        {
            Environment.Exit(EtatExplorateur.Appliquer(args[2] == "activer"));
            return;
        }
        // Appelé par l'installateur (en administrateur) et par le désinstallateur.
        if (args.Length >= 2 && args[1] == "--preparer-admin")
        {
            Environment.Exit(Installation.PreparerAdmin());
            return;
        }
        if (args.Length >= 2 && args[1] == "--desinstaller")
        {
            Environment.Exit(Installation.Desinstaller(args.Length >= 3 && args[2] == "effacer"));
            return;
        }

#if TEST_MAJ
        // Copie d'essai seulement : fenêtres pilotées par les tests automatiques.
        if (args.Length >= 3 && args[1] == "--essai-lecteur")
        {
            ApplicationConfiguration.Initialize();
            EssaiLecteur.Lancer(args[2], args[3..]);
            return;
        }
        if (args.Length >= 2 && args[1] == "--fenetre-maj")
        {
            ApplicationConfiguration.Initialize();
            Application.Run(new MisesAJourForm(Config.Charger().MisesAJour, () => Task.CompletedTask));
            return;
        }
#endif

        using var mutex = new Mutex(true, "Cirrova-instance-unique", out bool premier);
        if (!premier)
        {
            // Pas de fenêtre ici : tant qu'elle serait ouverte, cette copie garderait le verrou
            // et l'installateur croirait que l'appli tourne encore. La première copie affiche le message.
            if (EventWaitHandle.TryOpenExisting(Installation.EvenementDejaLance, out var signal))
                using (signal) signal.Set();
            return;
        }
        ApplicationConfiguration.Initialize();
        Application.Run(new TrayContext());
    }

    private static void Noter(Exception ex)
    {
        try
        {
            File.AppendAllText(Path.Combine(Config.Dossier, "erreurs.log"),
                $"{DateTime.Now:yyyy-MM-dd HH:mm:ss} · version {Presence.VersionAppli}{Environment.NewLine}{ex}{Environment.NewLine}{Environment.NewLine}");
        }
        catch { }
    }

    private static void Signaler(Exception ex)
    {
        Noter(ex);
        MessageBox.Show("Un problème est survenu, mais Cirrova continue de fonctionner :\n\n" + ex.Message +
                        "\n\nLe détail est noté dans erreurs.log (bouton « Ouvrir le dossier des réglages » dans « À propos »).",
            "Cirrova", MessageBoxButtons.OK, MessageBoxIcon.Warning);
    }
}
