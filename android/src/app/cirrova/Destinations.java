package app.cirrova;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import java.util.*;

/**
 * Derniers dossiers où des fichiers ont été envoyés. Proposés en premier quand on partage vers Cirrova, et directement dans
 * la fenêtre « Partager » d'Android (raccourcis de partage, voir res/xml/raccourcis.xml).
 */
public final class Destinations {
    private static final int MAX = 6, MAX_RACCOURCIS = 4;
    private static final String CATEGORIE = "app.cirrova.DOSSIER";

    public static final class Destination {
        public Lecteur lecteur;
        public String chemin;
        public String id() { return Chemins.doc(lecteur, chemin); }
        /** « Lecteur › dossier › sous-dossier ». */
        public String nom() {
            String r = lecteur.relatif(chemin);
            return lecteur.nom + (r.isEmpty() ? "" : " › " + r.substring(0, r.length() - 1).replace("/", " › "));
        }
    }

    /** Dossier désigné par « idLecteur:bucket/dossier/ », ou null si le lecteur n'existe plus ou ne montre plus ce bucket. */
    public static Destination lire(Context c, String id) {
        if (id == null) return null;
        Destination d = new Destination();
        d.lecteur = Reglages.lecteur(c, Chemins.lecteur(id));
        d.chemin = Chemins.chemin(id);
        return d.lecteur == null || d.chemin.isEmpty() || !Chemins.dossier(d.chemin) || !d.lecteur.montre(Chemins.bucket(d.chemin)) ? null : d;
    }

    public static List<Destination> recentes(Context c) {
        List<Destination> res = new ArrayList<>();
        for (String id : Reglages.texte(c, "destinations").split("\n")) {
            Destination d = lire(c, id);
            if (d != null) res.add(d);
        }
        return res;
    }

    public static void utiliser(Context c, Lecteur l, String dossier) {
        Destination n = new Destination();
        n.lecteur = l;
        n.chemin = dossier;
        List<String> ids = new ArrayList<>();
        ids.add(n.id());
        for (Destination d : recentes(c)) if (!ids.contains(d.id()) && ids.size() < MAX) ids.add(d.id());
        Reglages.texte(c, "destinations", String.join("\n", ids));
        publier(c);
    }

    /** Met à jour les raccourcis de la fenêtre « Partager » (un lecteur renommé ou supprimé change la liste). */
    public static void publier(Context c) {
        List<ShortcutInfo> res = new ArrayList<>();
        for (Destination d : recentes(c)) {
            if (res.size() == MAX_RACCOURCIS) break;
            String court = Chemins.nom(d.chemin);
            res.add(new ShortcutInfo.Builder(c, d.id())
                    .setShortLabel(court).setLongLabel(d.nom())
                    .setIcon(Icon.createWithResource(c, R.mipmap.ic_launcher))
                    .setCategories(Collections.singleton(CATEGORIE))
                    .setLongLived(true).setRank(res.size())
                    .setIntent(new Intent(c, MainActivity.class).setAction(Intent.ACTION_VIEW).putExtra(MainActivity.EXTRA_DOSSIER, d.id()))
                    .build());
        }
        try { c.getSystemService(ShortcutManager.class).setDynamicShortcuts(res); }
        catch (RuntimeException ignored) { }   // quota d'Android ou téléphone verrouillé : la liste dans l'appli suffit
    }
}
