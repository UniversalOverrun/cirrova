"""Faux graph.microsoft.com et www.googleapis.com, derrière un proxy HTTPS : faux-internet.py PORT CERTIFICAT CLE.

Le compte OneDrive a plusieurs espaces, comme certains vrais comptes : le premier de la liste n'est pas lisible, le bon est
celui de /me/drive, et son « Coffre-fort » refuse d'être ouvert. On peut y écrire de petits fichiers. Le compte Google contient un fichier et un document Google.
"""
import http.server, itertools, json, re, ssl, sys, threading, urllib.parse

contexte = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
contexte.load_cert_chain(sys.argv[2], sys.argv[3])
DATE = "2026-01-02T03:04:05Z"


class Refus(Exception):
    def __init__(self, http, code):
        self.http, self.code = http, code


# id → (id du parent, nom, contenu ; None pour un dossier)
arbre = {"BON!racine": (None, "racine", None), "BON!1": ("BON!racine", "note.txt", b"bonjour"), "BON!2": ("BON!racine", "Photos", None),
         "BON!3": ("BON!racine", "Coffre-fort", None), "BON!4": ("BON!2", "été.jpg", b"bonjour")}
dates, envois, verrou, numeros = {}, {}, threading.Lock(), itertools.count(5)


def ms_element(i):
    parent, nom, contenu = arbre[i]
    e = {"id": i, "name": nom, "size": len(contenu or b""), "lastModifiedDateTime": dates.get(i, DATE), "createdDateTime": DATE,
         "parentReference": {"driveId": "BON", "id": parent, "driveType": "personal", "path": "/drive/root:"},
         "fileSystemInfo": {"lastModifiedDateTime": dates.get(i, DATE), "createdDateTime": DATE}}
    if contenu is None:
        return {**e, "folder": {"childCount": 1}, **({} if parent else {"root": {}})}
    return {**e, "file": {"mimeType": "text/plain", "hashes": {}}}


def ms_enfant(parent, nom):
    return next((i for i, (p, n, _) in arbre.items() if p == parent and n.lower() == nom.lower()), None)


def ms_ecrire(dossier, nom, contenu):
    i = ms_enfant(dossier, nom) or f"BON!{next(numeros)}"
    arbre[i] = (dossier, nom, contenu)
    return ms_element(i)


def microsoft(methode, chemin, corps):
    if chemin.startswith("/envoi/") and methode == "PUT":   # morceau d'un envoi ; les fichiers d'essai tiennent en un seul
        return ms_ecrire(*envois.pop(chemin), corps)
    if chemin == "/v1.0/me/drives":
        return {"value": [{"id": "MAUVAIS", "name": "Métadonnées", "driveType": "personal"}, {"id": "BON", "name": "OneDrive", "driveType": "personal"}]}
    if chemin == "/v1.0/me/drive":
        return {"id": "BON", "name": "OneDrive", "driveType": "personal"}
    # Un élément se désigne par son id, ou par un chemin entre deux « : » à partir d'un dossier.
    m = re.fullmatch(r"/v1.0/drives/BON/(?:root|items/([^/:]+))(?::/(.+?):?)?(/children|/content|/createUploadSession)?", chemin)
    if not m:
        return None
    dossier, i, nom, action = None, m[1] or "BON!racine", "", m[3]
    if i not in arbre:
        raise Refus(404, "itemNotFound")
    for nom in (m[2] or "").split("/") if m[2] else []:
        if i is None:
            raise Refus(404, "itemNotFound")
        dossier, i = i, ms_enfant(i, nom)
    if methode == "PUT" and action == "/content":
        return ms_ecrire(dossier, nom, corps)
    if methode == "POST" and action == "/createUploadSession":
        adresse = f"/envoi/{next(numeros)}"
        envois[adresse] = (dossier, nom)
        return {"uploadUrl": "https://graph.microsoft.com" + adresse, "expirationDateTime": "2099-01-01T00:00:00Z"}
    if i is None:
        raise Refus(404, "itemNotFound")
    if action == "/children" and arbre[i][1] == "Coffre-fort":
        return None
    if methode == "POST" and action == "/children":
        nom = json.loads(corps)["name"]
        if ms_enfant(i, nom):
            raise Refus(409, "nameAlreadyExists")
        nouveau = f"BON!{next(numeros)}"
        arbre[nouveau] = (i, nom, None)
        return ms_element(nouveau)
    if methode == "GET" and action == "/children":
        return {"value": [ms_element(x) for x, (p, *_) in arbre.items() if p == i]}
    if methode == "GET" and action == "/content":
        return arbre[i][2]
    if methode == "PATCH":
        dates[i] = json.loads(corps).get("fileSystemInfo", {}).get("lastModifiedDateTime", DATE)
    if methode == "DELETE":
        del arbre[i]
        return b""
    return ms_element(i)


def google(chemin, q):
    f = lambda i, nom, mime, **p: {"id": i, "name": nom, "mimeType": mime, "modifiedTime": DATE, "createdTime": DATE, "parents": ["racine"], "trashed": False, **p}
    if chemin == "/drive/v3/files/root":
        return f("racine", "Mon Drive", "application/vnd.google-apps.folder")
    if chemin == "/drive/v3/files":
        if "'racine' in parents" not in q.get("q", [""])[0]:
            return {"files": []}
        return {"files": [f("1", "note.txt", "text/plain", size="7", md5Checksum="0" * 32),
                          f("2", "Budget", "application/vnd.google-apps.spreadsheet", webViewLink="https://docs.google.com/spreadsheets/d/2",
                            exportLinks={"application/pdf": "https://docs.google.com/export"})]}


class Service(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *a):
        pass

    def do_CONNECT(self):
        self.send_response(200)
        self.end_headers()
        self.hote = self.path.split(":")[0]
        try:
            s = contexte.wrap_socket(self.connection, server_side=True)
        except (ssl.SSLError, OSError):
            self.close_connection = True
            return
        self.connection, self.rfile, self.wfile = s, s.makefile("rb"), s.makefile("wb", 0)
        self.close_connection = False

    def do_GET(self):
        u = urllib.parse.urlparse(self.path)
        chemin, hote = urllib.parse.unquote(u.path), getattr(self, "hote", "")
        recu = self.rfile.read(int(self.headers.get("Content-Length") or 0))
        r, http, code = None, 400, "invalidResourceId"
        if self.headers.get("Authorization") == "Bearer essai" or chemin.startswith("/envoi/"):   # l'adresse d'envoi suffit, sans jeton
            try:
                with verrou:
                    if hote == "graph.microsoft.com":
                        r = microsoft(self.command, chemin, recu)
                    elif hote == "www.googleapis.com" and self.command == "GET":
                        r = google(chemin, urllib.parse.parse_qs(u.query))
            except Refus as e:
                http, code = e.http, e.code
        print(hote, self.command, self.path, "ok" if r is not None else f"refusé {code}", flush=True)
        corps = r if isinstance(r, bytes) else json.dumps(r or {"error": {"code": code, "message": "ObjectHandle is Invalid"}}).encode()
        self.send_response(http if r is None else 200 if r != b"" else 204)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(corps)))
        self.end_headers()
        self.wfile.write(corps)

    do_POST = do_PUT = do_PATCH = do_DELETE = do_GET


http.server.ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1])), Service).serve_forever()
