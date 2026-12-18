#!/usr/bin/env python3
"""Asaas falso para a colecao de contas (conta-bate-por-teste, DEC-408): so memoria, so no PC, nenhum dinheiro.

Guarda o que o backend mandou criar; a colecao le GET /sandbox/v3/payments/{id} e confere o valor e o split.
Uso: python3 scripts/asaas-falso.py [porta]
"""
import itertools
import json
import re
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

BASE = "/sandbox/v3"
ids = itertools.count(1)
payments = {}


class Handler(BaseHTTPRequestHandler):
    def _send(self, body, status=200):
        data = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def _body(self):
        if "chunked" not in (self.headers.get("Transfer-Encoding") or ""):
            return json.loads(self.rfile.read(int(self.headers.get("Content-Length") or 0)) or b"{}")
        data = b""
        while size := int(self.rfile.readline().split(b";")[0], 16):
            data += self.rfile.read(size)
            self.rfile.readline()
        self.rfile.readline()
        return json.loads(data or b"{}")

    def _handle(self):
        body = self._body() if self.command in ("POST", "PUT") else {}
        path = self.path.split("?")[0].removeprefix(BASE)
        n = next(ids)
        if self.command == "GET" and path == "/health":
            return self._send({"ok": True})
        if path == "/customers":
            return self._send({"data": []} if self.command == "GET" else {"id": f"cus_{n}"})
        if path == "/accounts":
            return self._send({"id": f"acc_{n}", "walletId": f"wallet_{n}", "apiKey": "descartada"})
        if path == "/payments" and self.command == "POST":
            pay = dict(body, id=f"pay_contas_{n}", status="PENDING", invoiceUrl=f"http://localhost/i/{n}")
            payments[pay["id"]] = pay
            return self._send(pay)
        found = re.fullmatch(r"/payments/([^/]+)(/pixQrCode)?", path)
        pay = payments.get(found.group(1)) if found else None
        if pay and found.group(2):
            return self._send({"payload": "00020126contas" + pay["id"], "encodedImage": "aW1n"})
        if pay and self.command == "DELETE":
            pay["status"] = "DELETED"
            return self._send({"id": pay["id"], "deleted": True})
        if pay and self.command == "GET":
            return self._send(pay)
        return self._send({"errors": [{"code": "not_found", "description": self.command + " " + path}]}, 404)

    do_GET = do_POST = do_PUT = do_DELETE = _handle

    def log_message(self, *args):
        pass


if __name__ == "__main__":
    ThreadingHTTPServer(("0.0.0.0", int(sys.argv[1]) if len(sys.argv) > 1 else 9099), Handler).serve_forever()
