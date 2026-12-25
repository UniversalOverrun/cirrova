package app.cirrova;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Fausse appli qui affiche le fichier reçu, sous trois noms : A et B acceptent le texte, C un autre type. */
public final class Visionneuse extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        TextView v = new TextView(this);
        String nom = getIntent().getComponent().getShortClassName().substring(1), contenu;
        try (InputStream in = getContentResolver().openInputStream(getIntent().getData())) { contenu = new String(S3.toutLire(in), StandardCharsets.UTF_8); }
        catch (Exception e) { contenu = e.toString(); }
        v.setText(nom + " : " + contenu.trim());
        setContentView(v);
    }
}
