#!/usr/bin/env bash
# medir-staging.sh (scripts-de-medicao, DEC-285): as medicoes do staging que estao na lista do Andre, um comando cada.
#
#   bash scripts/medir-staging.sh db-latency [--simular]   # latencia do banco (SELECT 1) e o plano da fila de espera
#   bash scripts/medir-staging.sh historico  [--simular]   # cria cortes de teste (confirma antes) e mede Historico e Relatorios
#
# So o STAGING (endereco fixo abaixo); nao aceita outro. O login (de um PROFISSIONAL do staging) e pedido na hora, com a senha
# oculta; nada e gravado nem impresso. --simular so mostra as chamadas, sem pedir login nem chamar nada. No fim imprime o resultado
# pronto para copiar no vupth-docs.
set -uo pipefail

STAGING="https://vupth-backend-ia.onrender.com"

modo="${1:-}"
simular=""
case "${2:-}" in
  "") ;;
  --simular) simular=1 ;;
  *) echo "opcao desconhecida: ${2} (so --simular)"; exit 2 ;;
esac
[[ $# -le 2 ]] || { echo "argumentos demais"; exit 2; }
case "$modo" in
  db-latency|historico) ;;
  *) echo "uso: bash scripts/medir-staging.sh <db-latency|historico> [--simular]"; exit 2 ;;
esac
if [[ -n "${VUPTH_BASE_URL:-}" && "${VUPTH_BASE_URL%/}" != "$STAGING" ]]; then
  echo "recusado: este script so mede o staging ($STAGING)"; exit 2
fi
command -v python3 >/dev/null || { echo "precisa do python3"; exit 1; }

MODO="$modo" SIMULAR="$simular" STAGING="$STAGING" python3 -I - <<'PY'
import getpass, json, os, sys, time, urllib.error, urllib.parse, urllib.request
from datetime import date, timedelta

BASE = os.environ["STAGING"]
MODO = os.environ["MODO"]
SIMULAR = bool(os.environ["SIMULAR"])
SEED_COUNT, SEED_DAYS, PAGE_SIZE = 300, 90, 20


def plano():
    chamadas = ["POST %s/auth/login  (o e-mail e a senha que voce digitar)" % BASE]
    if MODO == "db-latency":
        chamadas.append("GET  %s/test/db-latency?n=20" % BASE)
    else:
        chamadas += [
            "GET  %s/attendances?professionalId=<voce>&page=0&size=%d   (antes, 3 vezes)" % (BASE, PAGE_SIZE),
            "POST %s/test/finished-attendances?count=%d&days=%d   (so depois do seu 'sim')" % (BASE, SEED_COUNT, SEED_DAYS),
            "GET  %s/attendances?professionalId=<voce>&page=0,1,2&size=%d   (3 vezes cada)" % (BASE, PAGE_SIZE),
            "GET  %s/professional/me/reports?dateFrom=<hoje-90>&dateTo=<hoje>   (3 vezes)" % BASE,
        ]
    return chamadas


if SIMULAR:
    print("--simular: nada e chamado. Chamadas que o script faria:")
    for c in plano():
        print("  " + c)
    sys.exit(0)


def chamar(metodo, caminho, token=None, corpo=None):
    dados = json.dumps(corpo).encode() if corpo is not None else None
    req = urllib.request.Request(BASE + caminho, data=dados, method=metodo,
                                 headers={"Accept": "application/json", "Content-Type": "application/json"})
    if token:
        req.add_header("Authorization", "Bearer " + token)
    t0 = time.monotonic()
    try:
        with urllib.request.urlopen(req, timeout=120) as r:
            corpo_resp = r.read()
            return r.status, (time.monotonic() - t0) * 1000, (json.loads(corpo_resp) if corpo_resp else None)
    except urllib.error.HTTPError as e:
        return e.code, (time.monotonic() - t0) * 1000, None
    except urllib.error.URLError as e:
        sys.exit("sem conexao com o staging: %s" % e.reason)


print("Staging: %s (o primeiro acesso pode levar ~1 min: o Render acorda)" % BASE)
email = input("E-mail do profissional no staging: ").strip()
senha = getpass.getpass("Senha (nao aparece): ")
status, _, resp = chamar("POST", "/auth/login", corpo={"email": email, "password": senha})
del senha
if status != 200 or not resp:
    sys.exit("login recusado (%s). Confira o e-mail e a senha do staging." % status)
token = resp["tokens"]["access_token"]
eu = resp["user"]["id"]

linhas = ["Medicao do staging — %s — %s" % (MODO, time.strftime("%d/%m %H:%M"))]

if MODO == "db-latency":
    status, ms, out = chamar("GET", "/test/db-latency?n=20", token)
    if status != 200:
        sys.exit("/test/db-latency respondeu %s (o semeador do staging esta ligado?)" % status)
    linhas.append("SELECT 1: media %s ms, pior %s ms (%s vezes); chamada inteira %.0f ms"
                  % (out["select1_avg_ms"], out["select1_max_ms"], out["runs"], ms))
    plano_fila = out.get("waiting_queue_plan")
    if plano_fila:
        tempo = [l for l in plano_fila if "Execution Time" in l or "Planning Time" in l]
        linhas.append("Fila de espera (EXPLAIN ANALYZE): " + "; ".join(t.strip() for t in tempo))
    else:
        linhas.append("Fila de espera: sem plano (a conta nao e profissional com loja)")
else:
    def medir(caminho, vezes=3):
        tempos = []
        for _ in range(vezes):
            s, ms, _ = chamar("GET", caminho, token)
            if s != 200:
                return "erro %s" % s
            tempos.append(ms)
        tempos.sort()
        return "mediana %.0f ms (min %.0f, max %.0f)" % (tempos[len(tempos) // 2], tempos[0], tempos[-1])

    hist = "/attendances?professionalId=%s&size=%d&page=" % (eu, PAGE_SIZE)
    s, _, pagina = chamar("GET", hist + "0", token)
    total_antes = pagina.get("totalItems", "?") if isinstance(pagina, dict) else "?"
    linhas.append("Antes: historico pagina 0 — %s (itens no total: %s)" % (medir(hist + "0"), total_antes))

    resposta = input("Criar %d cortes de teste (FINALIZADOS, marcados como teste) nos ultimos %d dias na sua conta do staging? (sim/nao) "
                     % (SEED_COUNT, SEED_DAYS)).strip().lower()
    if resposta == "sim":
        s, ms, out = chamar("POST", "/test/finished-attendances?count=%d&days=%d" % (SEED_COUNT, SEED_DAYS), token)
        if s != 201:
            sys.exit("o semeador respondeu %s (404 = conta sem loja ou sem servico)" % s)
        linhas.append("Criados %s cortes de teste em %s dias (%.0f ms)" % (out["created"], out["days"], ms))
    else:
        linhas.append("Sem criar dados: mede o que ja existe")

    for p in (0, 1, 2):
        linhas.append("Historico pagina %d (%d por pagina): %s" % (p, PAGE_SIZE, medir(hist + str(p))))
    hoje = date.today()
    rel = "/professional/me/reports?dateFrom=%s&dateTo=%s" % (hoje - timedelta(days=SEED_DAYS), hoje)
    linhas.append("Relatorio do profissional (%d dias): %s" % (SEED_DAYS, medir(rel)))

print()
print("----- copie daqui -----")
print("\n".join(linhas))
print("----- ate aqui -----")
PY
