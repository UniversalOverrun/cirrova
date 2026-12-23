package app.cirrova;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * File d'attente des envois vers le cloud (gardée en base : elle survit à un redémarrage).
 * Un seul fil d'envoi, nouvel essai automatique en cas de coupure (10 s, 20 s, 40 s… jusqu'à 10 min).
 */
public final class Envois {

    public static final class Etat {
        public String lecteur, chemin;
        public long fait, total, debut;
        public double vitesse() {
            long ms = System.currentTimeMillis() - debut;
            return ms < 500 ? 0 : fait * 1000.0 / ms;
        }
    }

    public static volatile Etat enCours;
    public static volatile String attenteReseau;   // raison de l'attente (pas de réseau, Wi-Fi seulement), ou null
    private static Thread fil;
    private static final Object signal = new Object();
    private static final List<Runnable> ecouteurs = new CopyOnWriteArrayList<>();
    private static final Set<String> lecteursTouches = Collections.synchronizedSet(new HashSet<>());

    public static void ecouter(Runnable r) { ecouteurs.add(r); }
    public static void oublier(Runnable r) { ecouteurs.remove(r); }
    private static void prevenir() { for (Runnable r : ecouteurs) try { r.run(); } catch (Exception ignored) { } }

    public static synchronized boolean actif() { return fil != null && fil.isAlive(); }

    /** Programme l'envoi d'un fichier local vers « chemin ». */
    public static void ajouter(Context c, Lecteur l, String chemin, File local, boolean nouveau) {
        Base.get(c).ajouterEnvoi(l.id, chemin, local.getPath(), nouveau);
        Fournisseur.notifier(c, l, Chemins.parent(chemin));
        prevenir();
        reveiller(c);
    }

    public static void reveiller(Context c) {
        if (Base.get(c).tousLesEnvois().isEmpty()) return;
        demarrer(c);
        TransfertService.demarrer(c);
    }

    public static synchronized void demarrer(Context c) {
        if (fil != null && fil.isAlive()) { synchronized (signal) { signal.notifyAll(); } return; }
        final Context app = c.getApplicationContext();
        fil = new Thread(() -> boucle(app), "envois");
        fil.start();
    }

    public static void relancer(Context c) {
        Base.get(c).relancerTout();
        reveiller(c);
        synchronized (signal) { signal.notifyAll(); }
    }

    private static void attendre(long ms) {
        synchronized (signal) { try { signal.wait(Math.max(100, ms)); } catch (InterruptedException ignored) { } }
    }

    private static void boucle(Context c) {
        Base base = Base.get(c);
        while (true) {
            List<Base.Envoi> liste = base.tousLesEnvois();
            if (liste.isEmpty()) {
                synchronized (Envois.class) {
                    if (base.tousLesEnvois().isEmpty()) { fil = null; break; }
                }
                continue;
            }
            String raison = raisonAttente(c);
            attenteReseau = raison;
            if (raison != null) { prevenir(); attendre(15000); continue; }

            long maintenant = System.currentTimeMillis();
            Base.Envoi e = null;
            long prochain = Long.MAX_VALUE;
            for (Base.Envoi x : liste) {
                if (Fournisseur.enEcriture(x.lecteur, x.chemin) || maintenant - x.ajoute < 1500) {
                    prochain = Math.min(prochain, maintenant + 2000);   // encore en cours d'écriture : envoyé à la fermeture
                    continue;
                }
                if (x.prochain <= maintenant) { e = x; break; }
                prochain = Math.min(prochain, x.prochain);
            }
            if (e == null) { attendre(prochain - maintenant); continue; }
            envoyer(c, e);
        }
        enCours = null;
        attenteReseau = null;
        prevenir();
        // Tout est parti : on publie l'historique des lecteurs concernés pour les autres appareils.
        List<String> touches;
        synchronized (lecteursTouches) { touches = new ArrayList<>(lecteursTouches); lecteursTouches.clear(); }
        for (String id : touches) {
            Lecteur l = Reglages.lecteur(c, id);
            if (l != null) Journal.publier(c, l, true);
        }
        Cache.elaguerPlusTard(c);
    }

    private static void envoyer(Context c, Base.Envoi e) {
        Base base = Base.get(c);
        Lecteur l = Reglages.lecteur(c, e.lecteur);
        if (l == null) { base.annulerEnvoi(e.lecteur, e.chemin); return; }
        File f = new File(e.fichier);
        if (!f.exists()) {
            base.annulerEnvoi(e.lecteur, e.chemin);
            Journal.noterEnvoi(c, l, true, "Fichier local disparu avant l'envoi", e.chemin);
            return;
        }
        final Etat etat = new Etat();
        etat.lecteur = l.id; etat.chemin = e.chemin; etat.total = f.length(); etat.debut = System.currentTimeMillis();
        enCours = etat;
        prevenir();
        final long[] derniere = {0};
        try {
            if (conflit(c, l, e, f)) return;
            S3 s3 = l.client(c);
            String etag = s3.envoyer(Chemins.bucket(e.chemin), Chemins.cle(e.chemin), f, Chemins.mime(e.chemin), new S3.Progression() {
                @Override public void avance(long fait, long total) {
                    etat.fait = fait;
                    long t = System.currentTimeMillis();
                    if (t - derniere[0] > 500) { derniere[0] = t; prevenir(); }
                }
                @Override public boolean annule() { return false; }
            });
            // L'ETag annoncé à la lecture est celui qui sert à reconnaître une version plus récente.
            S3.Objet envoye = s3.info(Chemins.bucket(e.chemin), Chemins.cle(e.chemin));
            if (envoye != null && envoye.taille == f.length() && !envoye.etag.isEmpty()) etag = envoye.etag;
            Base.EntreeCache ec = base.cache(l.id, e.chemin);
            if (ec == null || !ec.fichier.equals(e.fichier)) {
                // le fichier envoyé devient la copie locale
                if (ec != null && !ec.fichier.equals(e.fichier)) new File(ec.fichier).delete();
            }
            base.cache(l.id, e.chemin, e.fichier, etag, f.length());
            base.terminerEnvoi(e);
            Journal.noterEnvoi(c, l, false, e.nouveau ? "Copied (new)" : "Copied (replaced existing)", e.chemin);
            lecteursTouches.add(l.id);
            Index.invalider(l, Chemins.parent(e.chemin));
            Fournisseur.notifier(c, l, Chemins.parent(e.chemin));
        } catch (IOException ex) {
            long delai = Math.min(600_000L, 10_000L << Math.min(e.essais, 6));
            base.echecEnvoi(e, S3.traduire(ex), System.currentTimeMillis() + delai);
            if (e.essais == 0 || e.essais % 5 == 4) Journal.noterEnvoi(c, l, true, "Échec de l'envoi : " + S3.traduire(ex), e.chemin);
            lecteursTouches.add(l.id);
        } finally {
            enCours = null;
            prevenir();
        }
    }

    /**
     * Le cloud a reçu une autre version depuis que ce fichier a été ouvert ici (ou créé hors connexion) : elle n'est pas
     * écrasée. Le fichier du téléphone est envoyé à côté, avec « (récupéré …) » dans son nom.
     */
    private static boolean conflit(Context c, Lecteur l, Base.Envoi e, File f) throws IOException {
        Base base = Base.get(c);
        Base.EntreeCache ec = base.cache(l.id, e.chemin);
        if (ec == null ? !e.nouveau : ec.etag.isEmpty()) return false;   // remplacement voulu, ou version d'origine inconnue
        S3.Objet cloud = l.client(c).info(Chemins.bucket(e.chemin), Chemins.cle(e.chemin));
        if (cloud == null || cloud.etag.isEmpty() || (ec != null && ec.etag.equals(cloud.etag))) return false;
        if (cloud.taille == f.length() && cloud.etag.equalsIgnoreCase(S3.empreinte(f, "MD5"))) return false;   // même contenu
        String nv = Chemins.recupere(e.chemin, f.lastModified());
        Cache.renommer(c, l.id, e.chemin, nv);
        base.oublierCache(l.id, nv);
        base.marquerNouveau(l.id, nv);
        Verrous.oublier(c, l, e.chemin);
        Fournisseur.notifier(c, l, Chemins.parent(e.chemin));
        App.alerte(c, "Version plus récente dans le cloud", "« " + Chemins.nom(e.chemin) + " » a changé dans le cloud entre-temps. "
                + "Rien n'est écrasé : ta version est envoyée à côté, sous le nom « " + Chemins.nom(nv) + " ».");
        return true;
    }

    /** null si on peut envoyer, sinon la raison. */
    public static String raisonAttente(Context c) {
        ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        Network n = cm.getActiveNetwork();
        NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
        if (nc == null || !nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return "En attente d'une connexion Internet";
        if (Reglages.wifiSeulement(c) && !nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
            return "En attente du Wi-Fi (option « Envoyer seulement en Wi-Fi »)";
        return null;
    }
}
