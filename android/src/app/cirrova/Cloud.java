package app.cirrova;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

/**
 * Ce que l'appli demande à un cloud. S3 (OVHcloud, Storj, Backblaze…) y répond directement ; Compte passe par le moteur
 * rclone pour Google Drive, SFTP, Azure et les autres. Une clé qui finit par « / » désigne un dossier.
 */
public interface Cloud {
    List<String> buckets() throws IOException;

    /** Liste un dossier (delimiteur = true) ou tout ce qui commence par prefixe (false). */
    S3.Liste lister(String bucket, String prefixe, boolean delimiteur) throws IOException;

    /** Y a-t-il au moins un élément qui commence par ce préfixe ? */
    boolean contient(String bucket, String prefixe) throws IOException;

    /** Infos d'un objet, ou null s'il n'existe pas. */
    S3.Objet info(String bucket, String cle) throws IOException;

    /** Télécharge un objet (ou une version précise) dans un flux. Renvoie l'ETag. */
    String telecharger(String bucket, String cle, String versionId, OutputStream sortie, S3.Progression prog) throws IOException;

    byte[] lire(String bucket, String cle) throws IOException;
    String ecrire(String bucket, String cle, byte[] donnees, String type) throws IOException;
    String envoyer(String bucket, String cle, File f, String type, S3.Progression prog) throws IOException;
    void supprimer(String bucket, String cle, String versionId) throws IOException;
    void copier(String bucketSrc, String cleSrc, String versionSrc, String bucketDst, String cleDst) throws IOException;
    void deplacer(String bucketSrc, String cleSrc, String bucketDst, String cleDst) throws IOException;

    /** Ce fichier a-t-il déjà le contenu de cet objet ? Dans le doute : non. */
    boolean memeContenu(S3.Objet o, File f) throws IOException;

    /** Vrai si supprimer, copier et deplacer acceptent un dossier entier. En S3, un dossier n'est que le début d'un nom. */
    boolean vraisDossiers();

    List<S3.Version> versions(String bucket, String prefixe) throws IOException;
    String versioning(String bucket) throws IOException;
    void activerVersioning(String bucket) throws IOException;
}
