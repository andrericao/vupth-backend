#!/usr/bin/env bash
# limpar-testes-producao.sh (DEC-471, BAK-15 · limpeza-dos-testes-da-producao) — quem roda e o Andre.
#
#   bash scripts/limpar-testes-producao.sh --ate AAAA-MM-DD
#
# Apaga as TRANSACOES feitas desde o comeco ate o fim do dia --ate (fuso de Sao Paulo): a vespera da abertura ao publico.
# As CONTAS ficam (pessoas, lojas, profissionais, servicos, campanhas, horarios). Numa execucao so:
#   1. backup: pg_dump completo em ~/vupth-backup/ (fora do repositorio), conferido com pg_restore --list;
#   2. mostra o total que vai apagar, por tipo, inclusive os agendamentos ainda marcados ou em aberto;
#   3. pede a confirmacao digitada (APAGAR ATE AAAA-MM-DD); qualquer outra coisa encerra sem apagar;
#   4. apaga tudo numa transacao so (erro = nada apagado) e mostra o resultado.
#
# O que sai: agendamentos e tudo o que depende deles (servicos do agendamento, avaliacoes, trocas de posicao, estimativas,
# faltas e multas, creditos de cupom e de indicacao, dividas, lancamentos do caixa do app, eventos do Asaas), pedidos de corte,
# ofertas de troca, encaixes, vagas geradas por agendamento e seus avisos, pagamentos de multa e ao profissional e resgates de
# campanha. As notas e o contador de faltas de cada conta sao refeitos a partir do que sobra.
# NAO saem (DEC-471, so transacoes): estabelecimentos, contas, profissionais, servicos, campanhas, horarios, alertas de vaga e de
# abertura, contadores de operacao e recibos de push.
# Fora do servidor (fica): o que o Asaas guarda (cobrancas, pagamentos liquidados, transferencias), Sentry, logs e backups antigos
# do Render.
#
# Os pagamentos ao profissional sao so de acrescimo (um gatilho recusa apagar): o script desliga esse gatilho so dentro da
# transacao e o religa antes do COMMIT. Depois, o script confere que ele segue ligado.
# O endereco do banco e pedido na hora, oculto; nada vai para o repositorio. Sem o --ate, ou com data futura, recusa.
set -uo pipefail

ate=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --ate) ate="${2:-}"; shift 2 ;;
    *) echo "opcao desconhecida: $1"; exit 2 ;;
  esac
done
[[ "$ate" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}$ ]] || { echo "uso: bash scripts/limpar-testes-producao.sh --ate AAAA-MM-DD"; exit 2; }
date -d "$ate" >/dev/null 2>&1 || { echo "data invalida: $ate"; exit 2; }
hoje="$(TZ=America/Sao_Paulo date +%Y-%m-%d)"
[[ "$ate" < "$hoje" ]] || { echo "recusado: --ate precisa ser antes de hoje ($hoje)"; exit 2; }
for c in psql pg_dump pg_restore; do command -v "$c" >/dev/null || { echo "precisa do $c"; exit 1; }; done

read -rsp "Endereco do banco (postgresql://...; nao aparece na tela): " DBURL; echo
[[ "$DBURL" == postgres* ]] || { echo "endereco invalido"; exit 2; }

export PGOPTIONS="-c TimeZone=America/Sao_Paulo -c statement_timeout=0"
q() { psql "$DBURL" -X -q -v ON_ERROR_STOP=1 -At -F $'\t' "$@"; }

servidor="$(q -c "SHOW server_version_num")" || { echo "nao conectou"; exit 1; }
cliente="$(pg_dump --version | grep -oE '[0-9]+' | head -1)"
(( servidor / 10000 <= cliente )) || { echo "o pg_dump ($cliente) e mais velho que o banco ($((servidor / 10000))): atualize antes"; exit 1; }

# ── 1. backup ─────────────────────────────────────────────────────────────
dir="$HOME/vupth-backup"; mkdir -p "$dir" && chmod 700 "$dir"
dump="$dir/producao_antes-da-limpeza_$(date +%Y-%m-%d_%H%M%S).dump"
echo "1/4 backup em $dump ..."
pg_dump "$DBURL" -Fc --no-owner --no-privileges -f "$dump" || { echo "backup falhou: nada foi apagado"; rm -f "$dump"; exit 1; }
chmod 600 "$dump"
pg_restore --list "$dump" | grep -q "TABLE DATA public attendance " || { echo "backup sem a tabela attendance: parei, nada foi apagado"; exit 1; }
echo "    ok: $(du -h "$dump" | cut -f1), $(pg_restore --list "$dump" | grep -c 'TABLE DATA') tabelas com dados"

# os conjuntos, iguais na conta e no apagar
CORTE="((DATE '$ate' + 1)::timestamp AT TIME ZONE 'America/Sao_Paulo')"
CONJUNTOS="
CREATE TEMP TABLE alvo_att ON COMMIT DROP AS SELECT id, status, asaas_payment_id FROM attendance WHERE created_at < $CORTE;
CREATE TEMP TABLE alvo_cr  ON COMMIT DROP AS SELECT id FROM cut_request
  WHERE created_at < $CORTE OR resulting_attendance_id IN (SELECT id FROM alvo_att);
CREATE TEMP TABLE alvo_so  ON COMMIT DROP AS SELECT id FROM swap_offer
  WHERE created_at < $CORTE OR resulting_attendance_id IN (SELECT id FROM alvo_att) OR requester_attendance_id IN (SELECT id FROM alvo_att);
CREATE TEMP TABLE alvo_vac ON COMMIT DROP AS SELECT id FROM vacancy
  WHERE created_at < $CORTE OR source_attendance_id IN (SELECT id FROM alvo_att) OR filled_attendance_id IN (SELECT id FROM alvo_att);
CREATE TEMP TABLE alvo_pp  ON COMMIT DROP AS SELECT id FROM professional_payment WHERE created_at < $CORTE;
"
A="(SELECT id FROM alvo_att)"
# tabela | condicao (o mesmo texto na conta e no DELETE, na ordem do DELETE)
ITENS=(
  "swap_offer_notice|swap_offer_id IN (SELECT id FROM alvo_so) OR attendance_id IN $A OR created_at < $CORTE"
  "swap_offer|id IN (SELECT id FROM alvo_so)"
  "cut_request|id IN (SELECT id FROM alvo_cr)"
  "vacancy_notice|vacancy_id IN (SELECT id FROM alvo_vac) OR attendance_id IN $A OR created_at < $CORTE"
  "vacancy|id IN (SELECT id FROM alvo_vac)"
  "fit_in_request|created_at < $CORTE OR resulting_attendance_id IN $A"
  "attendance_estimate|attendance_id IN $A OR recorded_at < $CORTE"
  "client_absence|attendance_id IN $A OR created_at < $CORTE"
  "client_penalty_event|attendance_id IN $A OR charged_attendance_id IN $A OR created_at < $CORTE"
  "penalty_payment|created_at < $CORTE"
  "coupon_credit|attendance_id IN $A OR created_at < $CORTE"
  "referral_credit|attendance_id IN $A OR created_at < $CORTE"
  "professional_debt|attendance_id IN $A OR created_at < $CORTE"
  "app_ledger|attendance_id IN $A OR created_at < $CORTE"
  "professional_payment|id IN (SELECT id FROM alvo_pp) OR reversal_of IN (SELECT id FROM alvo_pp)"
  "asaas_event|received_at < $CORTE OR external_reference IN (SELECT id::text FROM alvo_att) OR payment_id IN (SELECT asaas_payment_id FROM alvo_att WHERE asaas_payment_id IS NOT NULL)"
  "investigation_resolution|resolved_at < $CORTE"
  "campaign_redemption|redeemed_at < $CORTE"
  "attendance|id IN $A"
)
contas() {
  # numa transacao que volta atras (ROLLBACK): a conta nao muda nada
  local sql="BEGIN; $CONJUNTOS"
  sql+=" SELECT 'agendamentos ainda marcados ou em aberto (saem tambem)', count(*) FROM alvo_att
           WHERE status IN ('SCHEDULED','IN_PROGRESS','PAUSED','LATE','INTENTION')"
  for it in "${ITENS[@]}"; do
    sql+=" UNION ALL SELECT '${it%%|*}', count(*) FROM ${it%%|*} WHERE ${it#*|}"
  done
  q <<< "$sql; ROLLBACK;" | column -t -s $'\t'
}

# ── 2. o total ────────────────────────────────────────────────────────────
echo
echo "2/4 o que sai (tudo criado ate $ate, fuso de Sao Paulo; as contas ficam):"
contas || { echo "a conta falhou: nada foi apagado"; exit 1; }

# ── 3. confirmacao ────────────────────────────────────────────────────────
echo
echo "3/4 Para apagar, digite exatamente: APAGAR ATE $ate"
read -r resposta
[[ "$resposta" == "APAGAR ATE $ate" ]] || { echo "nao confirmado: nada foi apagado (o backup fica em $dump)"; exit 0; }

# ── 4. apagar, numa transacao so ─────────────────────────────────────────
# professional_payment e so de acrescimo (gatilho trg_professional_payment_immutable, 97-finance/076): o gatilho e desligado so
# dentro desta transacao e religado antes do COMMIT; se algo falhar, tudo volta e ele segue ligado.
sql="$CONJUNTOS ALTER TABLE professional_payment DISABLE TRIGGER trg_professional_payment_immutable;"
for it in "${ITENS[@]}"; do
  sql+=" DELETE FROM ${it%%|*} WHERE ${it#*|};"
done
sql+=" ALTER TABLE professional_payment ENABLE TRIGGER trg_professional_payment_immutable;"
sql+="
WITH r AS (SELECT p.id, coalesce(sum(ar.score), 0) AS s, count(ar.id) AS n FROM professional p
             LEFT JOIN attendance a ON a.professional_id = p.id LEFT JOIN attendance_rating ar ON ar.attendance_id = a.id
            GROUP BY p.id)
UPDATE professional p SET rating_sum = r.s, rating_count = r.n FROM r
 WHERE p.id = r.id AND (p.rating_sum IS DISTINCT FROM r.s OR p.rating_count IS DISTINCT FROM r.n);
UPDATE client c SET strike_count = 0, late_count = 0
 WHERE (c.strike_count <> 0 OR c.late_count <> 0)
   AND NOT EXISTS (SELECT 1 FROM client_absence x WHERE x.client_id = c.id)
   AND NOT EXISTS (SELECT 1 FROM client_penalty_event x WHERE x.client_id = c.id);
"
echo "4/4 apagando ..."
q -1 <<< "$sql" >/dev/null || { echo "ERRO: a transacao voltou atras, nada foi apagado. Backup: $dump"; exit 1; }

echo
echo "Resultado (o que sobrou ate $ate; tudo deve estar 0):"
contas
[[ "$(q -c "SELECT tgenabled FROM pg_trigger WHERE tgname = 'trg_professional_payment_immutable'")" == "O" ]] \
  && echo "gatilho dos pagamentos ao profissional: ligado de novo" \
  || echo "ATENCAO: o gatilho trg_professional_payment_immutable nao esta ligado; avise o Backend"
echo
echo "Pronto. Backup do antes: $dump"
echo "Para voltar tudo: pg_restore --clean --if-exists --no-owner -d <endereco> \"$dump\""
