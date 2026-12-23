"""Serveur FTPS (TLS explicite) pour tester.sh : serveur-ftps.py DOSSIER PORT CERTIFICAT CLÉ MOT_DE_PASSE. Il faut pyftpdlib et pyopenssl."""
import sys
from pyftpdlib.authorizers import DummyAuthorizer
from pyftpdlib.handlers import TLS_FTPHandler
from pyftpdlib.servers import FTPServer

dossier, port, certificat, cle, mdp = sys.argv[1:]
droits = DummyAuthorizer()
droits.add_user("essai", mdp, dossier, perm="elradfmwMT")
TLS_FTPHandler.authorizer = droits
TLS_FTPHandler.certfile, TLS_FTPHandler.keyfile = certificat, cle
TLS_FTPHandler.tls_control_required = TLS_FTPHandler.tls_data_required = True
FTPServer(("127.0.0.1", int(port)), TLS_FTPHandler).serve_forever()
