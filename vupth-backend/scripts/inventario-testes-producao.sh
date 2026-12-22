#!/usr/bin/env bash
# inventario-testes-producao.sh (DEC-471, BAK-15 · limpeza-dos-testes-da-producao) — passo 1: SO LEITURA.
#
#   bash scripts/inventario-testes-producao.sh [--de AAAA-MM-DD] [--ate AAAA-MM-DD]
#
# O alvo sao as TRANSACOES do periodo do teste fechado do Google Play, nao as contas dos testadores (esclarecimento do
# Andre, 22/12). O script mostra, POR DIA (fuso de Sao Paulo), do primeiro ao ultimo dia com movimento:
#   contas novas · agendamentos criados · ainda marcados ou em aberto (abertos) · com pagamento · pagos · pedidos de corte · eventos do Asaas · multas · pagamentos ao
#   profissional · dividas · creditos de cupom
# Com --de/--ate, mostra tambem o total do periodo: e o que o passo 4 apagaria, depois do "sim" do Andre as datas.
#
# Seguranca:
#   - a sessao abre com default_transaction_read_only=on e o script confere isso antes de tudo (o banco recusa escrita);
#   - o endereco do banco e pedido na hora, oculto; nada e gravado no repositorio;
#   - so contagens (nenhum nome, e-mail ou id): pode ir ao vupth-docs. Copia em ~/vupth-inventario/<data-hora>/.
set -uo pipefail

de="" ; ate=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --de) de="${2:-}"; shift 2 ;;
    --ate) ate="${2:-}"; shift 2 ;;
    *) echo "opcao desconhecida: $1"; exit 2 ;;
  esac
done
for d in "$de" "$ate"; do
  [[ -z "$d" || "$d" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}$ ]] || { echo "datas no formato AAAA-MM-DD"; exit 2; }
done
[[ -z "$de" && -z "$ate" || -n "$de" && -n "$ate" ]] || { echo "use --de e --ate juntos"; exit 2; }
command -v psql >/dev/null || { echo "precisa do psql"; exit 1; }

read -rsp "Endereco do banco da PRODUCAO (postgresql://...; nao aparece na tela): " DBURL; echo
[[ "$DBURL" == postgres* ]] || { echo "endereco invalido"; exit 2; }

saida="$HOME/vupth-inventario/$(date +%Y-%m-%d_%H%M%S)"
mkdir -p "$saida" && chmod 700 "$HOME/vupth-inventario" "$saida"

export PGOPTIONS="-c default_transaction_read_only=on -c statement_timeout=60000 -c TimeZone=America/Sao_Paulo"
roda() { psql "$DBURL" -X -q -v ON_ERROR_STOP=1 -At -F $'\t' -c "$1"; }

roda "SHOW default_transaction_read_only" | grep -qx on || { echo "a sessao nao ficou so leitura: parei"; exit 1; }

# um "dia" por tabela; a coluna de data de cada uma
EVENTOS="
  SELECT created_at::date AS dia, 'contas' AS k FROM base_user
  UNION ALL SELECT created_at::date, 'agend' FROM attendance
  UNION ALL SELECT created_at::date, 'abertos' FROM attendance WHERE status IN ('SCHEDULED','IN_PROGRESS','PAUSED','LATE','INTENTION')
  UNION ALL SELECT created_at::date, 'com_pag' FROM attendance WHERE payment_status IS NOT NULL
  UNION ALL SELECT payment_confirmed_at::date, 'pagos' FROM attendance WHERE payment_confirmed_at IS NOT NULL
  UNION ALL SELECT created_at::date, 'pedidos' FROM cut_request
  UNION ALL SELECT received_at::date, 'asaas' FROM asaas_event
  UNION ALL SELECT created_at::date, 'multas' FROM penalty_payment
  UNION ALL SELECT created_at::date, 'pag_prof' FROM professional_payment
  UNION ALL SELECT created_at::date, 'dividas' FROM professional_debt
  UNION ALL SELECT created_at::date, 'cupom' FROM coupon_credit
"
COLUNAS="count(*) FILTER (WHERE k='contas'), count(*) FILTER (WHERE k='agend'), count(*) FILTER (WHERE k='abertos'), count(*) FILTER (WHERE k='com_pag'),
  count(*) FILTER (WHERE k='pagos'), count(*) FILTER (WHERE k='pedidos'), count(*) FILTER (WHERE k='asaas'),
  count(*) FILTER (WHERE k='multas'), count(*) FILTER (WHERE k='pag_prof'), count(*) FILTER (WHERE k='dividas'),
  count(*) FILTER (WHERE k='cupom')"
CAB=$'dia\tcontas\tagend\tabertos\tcom_pag\tpagos\tpedidos\tasaas\tmultas\tpag_prof\tdividas\tcupom'

{
  echo "== por dia (fuso de Sao Paulo; so contagens) =="
  { echo "$CAB"; roda "SELECT dia, $COLUNAS FROM ($EVENTOS) e WHERE dia IS NOT NULL GROUP BY dia ORDER BY dia"; } | column -t -s $'\t'
  if [[ -n "$de" ]]; then
    echo
    echo "== total de $de a $ate (o que o passo 4 apagaria, inclusive os abertos; as contas NAO saem) =="
    { echo "${CAB/dia/periodo}"; roda "SELECT '$de..$ate', $COLUNAS FROM ($EVENTOS) e
        WHERE dia BETWEEN DATE '$de' AND DATE '$ate'"; } | column -t -s $'\t'
    echo
    echo "== depois de $ate (fica) =="
    { echo "${CAB/dia/periodo}"; roda "SELECT 'depois', $COLUNAS FROM ($EVENTOS) e WHERE dia > DATE '$ate'"; } | column -t -s $'\t'
  fi
} | tee "$saida/inventario.txt"
chmod 600 "$saida/inventario.txt"
echo
echo "Copia: $saida/inventario.txt"
echo "Nada foi apagado nem mudado: a sessao era so leitura."
