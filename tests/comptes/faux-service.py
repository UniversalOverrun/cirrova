"""Faux service de connexion (OAuth) pour tester.sh : /oui accepte aussitôt, /non refuse, /jeton donne un jeton."""
import http.server, json, sys, urllib.parse


class Service(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def do_GET(self):
        u = urllib.parse.urlparse(self.path)
        q = {k: v[0] for k, v in urllib.parse.parse_qs(u.query).items()}
        reponse = {"code": "essai"} if u.path == "/oui" else {"error": "access_denied"}
        self.send_response(302)
        self.send_header("Location", q["redirect_uri"] + "?" + urllib.parse.urlencode({"state": q["state"], **reponse}))
        self.end_headers()

    def do_POST(self):
        self.rfile.read(int(self.headers["Content-Length"]))
        corps = json.dumps({"access_token": "essai", "refresh_token": "renouveler", "token_type": "bearer", "expires_in": 3600}).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.end_headers()
        self.wfile.write(corps)


http.server.HTTPServer(("127.0.0.1", int(sys.argv[1])), Service).serve_forever()
