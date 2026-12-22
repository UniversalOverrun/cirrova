"""Fabrique et signe version.json, l'annonce lue par l'appli pour se mettre à jour.

    python annonce.py VERSION INSTALLATEUR CLE_PRIVEE.pem CLE_PUBLIQUE.pem SORTIE

La signature est aussitôt vérifiée avec la clé publique embarquée dans l'appli : si les deux clés ne vont pas
ensemble, rien n'est produit (sinon plus aucun PC n'accepterait les mises à jour).
"""
import base64
import datetime
import hashlib
import json
import pathlib
import subprocess
import sys
import tempfile


def main() -> None:
    version, installateur, privee, publique, sortie = sys.argv[1:]
    fichier = pathlib.Path(installateur)
    contenu = fichier.read_bytes()
    annonce = json.dumps({
        "Version": version,
        "Fichier": fichier.name,
        "Sha256": hashlib.sha256(contenu).hexdigest(),
        "Taille": len(contenu),
        "Date": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
    })
    with tempfile.TemporaryDirectory() as dossier:
        texte, signature = pathlib.Path(dossier, "annonce"), pathlib.Path(dossier, "signature")
        texte.write_bytes(annonce.encode())
        subprocess.run(["openssl", "dgst", "-sha256", "-sign", privee, "-out", signature, texte], check=True)
        subprocess.run(["openssl", "dgst", "-sha256", "-verify", publique, "-signature", signature, texte], check=True)
        signee = {"Annonce": annonce, "Signature": base64.b64encode(signature.read_bytes()).decode()}
    pathlib.Path(sortie).write_text(json.dumps(signee), encoding="utf-8")


if __name__ == "__main__":
    main()
