"""Faux graph.microsoft.com et www.googleapis.com, derrière un proxy HTTPS : faux-internet.py PORT CERTIFICAT CLE.

Le compte OneDrive a plusieurs espaces, comme certains vrais comptes : le premier de la liste n'est pas lisible, le bon est
celui de /me/drive, et son « Coffre-fort » refuse d'être ouvert. Le compte Google contient un fichier et un document Google.
"""
import http.server, json, re, ssl, sys, urllib.parse

contexte = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
contexte.load_cert_chain(sys.argv[2], sys.argv[3])
DATE = "2026-01-02T03:04:05Z"


def ms_element(nom, dossier=False, **plus):
    e = {"id": "BON!" + nom, "name": nom, "size": 7, "lastModifiedDateTime": DATE, "createdDateTime": DATE, "parentReference": {"driveId": "BON", "id": "BON!racine", "driveType": "personal", "path": "/drive/root:"},
         "fileSystemInfo": {"lastModifiedDateTime": DATE, "createdDateTime": DATE}, **plus}
    e["folder" if dossier else "file"] = {"childCount": 1} if dossier else {"mimeType": "text/plain", "hashes": {}}
    return e


def microsoft(chemin):
    if chemin == "/v1.0/me/drives":
        return {"value": [{"id": "MAUVAIS", "name": "Métadonnées", "driveType": "personal"}, {"id": "BON", "name": "OneDrive", "driveType": "personal"}]}
    if chemin == "/v1.0/me/drive":
        return {"id": "BON", "name": "OneDrive", "driveType": "personal"}
    if re.fullmatch(r"/v1.0/drives/BON/(root|items/BON!racine)", chemin):
        return {**ms_element("racine", True), "root": {}}
    if re.fullmatch(r"/v1.0/drives/BON/(root|items/BON!racine)/children", chemin):
        return {"value": [ms_element("note.txt"), ms_element("Photos", True), ms_element("Coffre-fort", True)]}
    if chemin == "/v1.0/drives/BON/items/BON!Photos/children":
        return {"value": [ms_element("été.jpg")]}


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
        r = microsoft(chemin) if hote == "graph.microsoft.com" else google(chemin, urllib.parse.parse_qs(u.query)) if hote == "www.googleapis.com" else None
        if self.headers.get("Authorization") != "Bearer essai":
            r = None
        print(hote, self.path, "ok" if r else "refusé", flush=True)
        corps = json.dumps(r or {"error": {"code": "invalidResourceId", "message": "ObjectHandle is Invalid"}}).encode()
        self.send_response(200 if r else 400)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(corps)))
        self.end_headers()
        self.wfile.write(corps)


http.server.ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1])), Service).serve_forever()
