package app.cirrova;

import android.content.Context;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;

/**
 * Buckets par lesquels un lecteur échange avec les autres appareils : liste des appareils, historique et verrous, dans le
 * dossier interne .cirrova de chaque bucket. Mêmes règles que Partage.cs de l'appli Windows : deux appareils se retrouvent
 * dès qu'ils ont un bucket en commun, même si l'un montre ce seul bucket et l'autre « (tous les buckets) ». Pour ne pas
 * créer de dossier .cirrova partout, un lecteur à plusieurs buckets se limite à ceux qui en ont déjà un et à ceux où ce
 * téléphone a travaillé.
 */
public final class Echanges {
    private static final long VALIDITE = 5 * 60_000L, APRES_ECHEC = 30_000L;

    private static final class Etat {
        List<String> compte = new ArrayList<>();      // buckets affichés par le lecteur
        List<String> trouves = new ArrayList<>();     // ceux où un .cirrova existe déjà
        final Set<String> utilises = ConcurrentHashMap.newKeySet();
        long prochaine;
        volatile String erreur;
    }

    private static final class Sonde { String bucket, erreur; boolean lisible, partage; }

    private static final Map<String, Etat> etats = new ConcurrentHashMap<>();
    private static final ExecutorService sondes = Executors.newFixedThreadPool(4);

    // Le réglage du lecteur fait partie de la clé : le changer repart de zéro.
    private static Etat de(Lecteur l) { return etats.computeIfAbsent(l.id + "|" + l.endpoint() + "|" + l.bucket, k -> new Etat()); }

    /** Pourquoi les buckets n'ont pas pu être trouvés (null si tout va bien). */
    public static String erreur(Lecteur l) { return de(l).erreur; }

    /** Ce téléphone utilise des fichiers de ces buckets : il doit y être visible des autres. */
    public static void utiliser(Lecteur l, Collection<String> buckets) {
        if (l.tous() || l.multi()) de(l).utilises.addAll(buckets);
    }

    /** Buckets où échanger. Liste vide si aucun n'est joignable : voir erreur(). */
    public static List<String> buckets(Context c, Lecteur l) {
        if (!l.tous() && !l.multi()) return l.buckets();
        Etat e = de(l);
        synchronized (e) {
            if (System.currentTimeMillis() >= e.prochaine) {
                chercher(c, l, e);
                e.prochaine = System.currentTimeMillis() + (e.erreur == null ? VALIDITE : APRES_ECHEC);
            }
            TreeSet<String> res = new TreeSet<>(e.trouves);
            for (String b : e.utilises) if (e.compte.contains(b)) res.add(b);
            // Personne n'a encore rien partagé : un point de rendez-vous que tous les appareils choisissent de la même façon.
            if (res.isEmpty() && !e.compte.isEmpty()) res.add(e.compte.get(0));
            return new ArrayList<>(res);
        }
    }

    private static void chercher(Context c, Lecteur l, Etat e) {
        final Cloud s3;
        List<String> compte;
        try {
            s3 = l.client(c);
            compte = l.tous() ? s3.buckets() : l.buckets();
        } catch (IOException ex) { e.erreur = S3.traduire(ex); return; }   // on garde les buckets déjà connus

        List<Future<Sonde>> attente = new ArrayList<>();
        for (String b : compte) attente.add(sondes.submit(() -> {
            Sonde x = new Sonde();
            x.bucket = b;
            try { x.partage = s3.contient(b, Chemins.INTERNE + "/"); x.lisible = true; }
            catch (IOException ex) { x.erreur = S3.traduire(ex); }
            return x;
        }));
        TreeSet<String> lisibles = new TreeSet<>();
        List<String> trouves = new ArrayList<>();
        String erreur = null;
        for (Future<Sonde> f : attente) {
            Sonde x;
            try { x = f.get(); } catch (InterruptedException | ExecutionException ex) { continue; }
            // Un bucket illisible un instant (réseau) reste partagé s'il l'était déjà.
            if (x.partage || (!x.lisible && e.trouves.contains(x.bucket))) trouves.add(x.bucket);
            if (x.lisible || e.compte.contains(x.bucket)) lisibles.add(x.bucket);
            else if (erreur == null) erreur = x.erreur;
        }
        e.trouves = trouves;
        e.compte = new ArrayList<>(lisibles);
        e.erreur = !lisibles.isEmpty() ? null : compte.isEmpty() ? "aucun bucket sur ce compte" : erreur;
    }
}
