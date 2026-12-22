#!/usr/bin/env bash
# inventario-testes-producao.sh (DEC-471, BAK-15 · limpeza-dos-testes-da-producao) — passo 1: SO LEITURA.
#
#   bash scripts/inventario-testes-producao.sh [--testadores ARQ] [--ficam ARQ] [--ate AAAA-MM-DD]
#
# Conta o que parece teste na producao, por criterio, sem apagar nem mudar nada:
#   - a sessao abre com default_transaction_read_only=on (o banco recusa qualquer escrita);
#   - o endereco do banco e pedido na hora, oculto; nada e gravado no repositorio.
# Na tela: so contagens por tipo (pode ir ao vupth-docs). Os ids e e-mails vao para ~/vupth-inventario/<data-hora>/ (fora do
# repositorio, so o dono le) — sao a lista que o Andre aprova no passo 2.
#
# Criterios (cada um contado a parte):
#   dominio   e-mail em dominio de teste: example.com, vupth.test, seed.dev, teste.com, test.com, mailinator.com, yopmail.com
#   palavra   e-mail com "teste" ou "test" antes do @ (so candidato: pode ser pessoa real)
#   lista     e-mails do arquivo --testadores (um por linha; os testadores do teste fechado do Play)
#   --ate     so contas criadas ate essa data (inclusive)
#   --ficam   e-mails que nunca entram, mesmo batendo num criterio (um por linha)
set -uo pipefail

testadores="" ; ficam="" ; ate=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --testadores) testadores="${2:-}"; shift 2 ;;
    --ficam) ficam="${2:-}"; shift 2 ;;
    --ate) ate="${2:-}"; shift 2 ;;
    *) echo "opcao desconhecida: $1"; exit 2 ;;
  esac
done
command -v psql >/dev/null || { echo "precisa do psql"; exit 1; }
command -v python3 >/dev/null || { echo "precisa do python3"; exit 1; }
[[ -z "$ate" || "$ate" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}$ ]] || { echo "--ate no formato AAAA-MM-DD"; exit 2; }
for f in "$testadores" "$ficam"; do
  [[ -z "$f" || -r "$f" ]] || { echo "nao consigo ler $f"; exit 2; }
done

# lista de e-mails -> VALUES em SQL (aspas escapadas; so letras de e-mail)
valores() {
  python3 -I - "$1" <<'PY'
import re, sys
path = sys.argv[1]
emails = []
if path:
    for line in open(path, encoding="utf-8"):
        e = line.strip().lower()
        if e and re.fullmatch(r"[a-z0-9._%+\-]+@[a-z0-9.\-]+", e):
            emails.append("('" + e.replace("'", "''") + "')")
print(",".join(emails) if emails else "(NULL)")
PY
}
LISTA="$(valores "$testadores")"
FICAM="$(valores "$ficam")"
ATE_SQL="TRUE"
[[ -n "$ate" ]] && ATE_SQL="u.created_at < DATE '$ate' + 1"

read -rsp "Endereco do banco da PRODUCAO (postgresql://...; nao aparece na tela): " DBURL; echo
[[ "$DBURL" == postgres* ]] || { echo "endereco invalido"; exit 2; }

saida="$HOME/vupth-inventario/$(date +%Y-%m-%d_%H%M%S)"
mkdir -p "$saida" && chmod 700 "$HOME/vupth-inventario" "$saida"

CTE="
WITH lista(email) AS (VALUES $LISTA),
     ficam(email) AS (VALUES $FICAM),
     cand AS (
       SELECT u.id, lower(u.email) AS email, u.created_at,
              (split_part(lower(u.email),'@',2) IN ('example.com','vupth.test','seed.dev','teste.com','test.com',
                                                   'mailinator.com','yopmail.com')) AS por_dominio,
              (split_part(lower(u.email),'@',1) ~ 'test') AS por_palavra,
              (lower(u.email) IN (SELECT email FROM lista WHERE email IS NOT NULL)) AS por_lista
         FROM base_user u
        WHERE u.email IS NOT NULL AND u.deleted_at IS NULL AND $ATE_SQL
          AND lower(u.email) NOT IN (SELECT email FROM ficam WHERE email IS NOT NULL)),
     t AS (SELECT * FROM cand WHERE por_dominio OR por_lista),
     lojas AS (SELECT e.id FROM establishment e WHERE e.owner_id IN (SELECT id FROM t)),
     atend AS (
       SELECT a.id, a.payment_status,
              (a.client_id IS NULL OR a.client_id IN (SELECT id FROM t)) AS cliente_teste,
              (a.professional_id IN (SELECT id FROM t) OR a.establishment_id IN (SELECT id FROM lojas)) AS lado_loja_teste
         FROM attendance a
        WHERE a.client_id IN (SELECT id FROM t) OR a.professional_id IN (SELECT id FROM t)
           OR a.establishment_id IN (SELECT id FROM lojas))
"

export PGOPTIONS="-c default_transaction_read_only=on -c statement_timeout=60000"
roda() { psql "$DBURL" -X -q -v ON_ERROR_STOP=1 -At -F $'\t' -c "$1"; }

roda "SHOW default_transaction_read_only" | grep -qx on || { echo "a sessao nao ficou so leitura: parei"; exit 1; }

echo "== contagens (sem dado pessoal; pode ir ao vupth-docs) =="
roda "$CTE
SELECT 'contas: total ativo na base', count(*) FROM base_user u WHERE u.deleted_at IS NULL
UNION ALL SELECT 'contas: por dominio de teste', count(*) FROM cand WHERE por_dominio
UNION ALL SELECT 'contas: pela lista de testadores', count(*) FROM cand WHERE por_lista
UNION ALL SELECT 'contas: so pela palavra test (candidatas, fora da lista final)', count(*) FROM cand WHERE por_palavra AND NOT por_dominio AND NOT por_lista
UNION ALL SELECT 'contas: lista final (dominio ou lista)', count(*) FROM t
UNION ALL SELECT 'lojas dessas contas', count(*) FROM lojas
UNION ALL SELECT 'atendimentos ligados', count(*) FROM atend
UNION ALL SELECT 'atendimentos so entre contas de teste', count(*) FROM atend WHERE cliente_teste AND lado_loja_teste
UNION ALL SELECT 'atendimentos com conta real do outro lado (ficam)', count(*) FROM atend WHERE NOT (cliente_teste AND lado_loja_teste)
UNION ALL SELECT 'atendimentos com pagamento registrado', count(*) FROM atend WHERE payment_status IS NOT NULL
UNION ALL SELECT 'pedidos de corte ligados', count(*) FROM cut_request c
            WHERE c.client_id IN (SELECT id FROM t) OR c.professional_id IN (SELECT id FROM t)
               OR c.establishment_id IN (SELECT id FROM lojas)" | column -t -s $'\t'

roda "$CTE SELECT id, email, created_at, por_dominio, por_palavra, por_lista FROM cand
       WHERE por_dominio OR por_lista OR por_palavra ORDER BY created_at" > "$saida/contas.tsv"
roda "$CTE SELECT id FROM lojas" > "$saida/lojas.tsv"
roda "$CTE SELECT id, payment_status, cliente_teste AND lado_loja_teste AS so_teste FROM atend" > "$saida/atendimentos.tsv"
chmod 600 "$saida"/*.tsv
echo
echo "Lista para o Andre aprovar (fora do repositorio): $saida"
echo "Nada foi apagado nem mudado: a sessao era so leitura."
