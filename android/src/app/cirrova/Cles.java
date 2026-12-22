package app.cirrova;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Clés S3 chiffrées par une clé du coffre matériel d'Android (Android Keystore), qui ne quitte jamais
 * le téléphone. Équivalent du Gestionnaire d'identification Windows.
 */
public final class Cles {
    private static final String ALIAS = "Cirrova-cles";
    private static final String PREFS = "cles";

    private static SecretKey cle() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return ((KeyStore.SecretKeyEntry) ks.getEntry(ALIAS, null)).getSecretKey();
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return g.generateKey();
    }

    public static void enregistrer(Context ctx, String id, String acces, String secrete) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, cle());
            byte[] iv = c.getIV();
            byte[] ct = c.doFinal((acces.trim() + "\n" + secrete.trim()).getBytes(StandardCharsets.UTF_8));
            byte[] tout = new byte[iv.length + ct.length + 1];
            tout[0] = (byte) iv.length;
            System.arraycopy(iv, 0, tout, 1, iv.length);
            System.arraycopy(ct, 0, tout, 1 + iv.length, ct.length);
            prefs(ctx).edit().putString(id, Base64.encodeToString(tout, Base64.NO_WRAP)).apply();
        } catch (Exception e) { throw new RuntimeException("Impossible de protéger les clés : " + e.getMessage(), e); }
    }

    /** { clé d'accès, clé secrète } ou null. */
    public static String[] lire(Context ctx, String id) {
        String s = prefs(ctx).getString(id, null);
        if (s == null) return null;
        try {
            byte[] tout = Base64.decode(s, Base64.NO_WRAP);
            int n = tout[0];
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, cle(), new GCMParameterSpec(128, tout, 1, n));
            String clair = new String(c.doFinal(tout, 1 + n, tout.length - 1 - n), StandardCharsets.UTF_8);
            int i = clair.indexOf('\n');
            return i < 0 ? null : new String[]{clair.substring(0, i), clair.substring(i + 1)};
        } catch (Exception e) { return null; }
    }

    public static void supprimer(Context ctx, String id) { prefs(ctx).edit().remove(id).apply(); }

    private static SharedPreferences prefs(Context ctx) { return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
}
