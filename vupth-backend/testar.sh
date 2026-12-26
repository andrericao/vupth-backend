#!/usr/bin/env bash
# Teste do Andre antes do push (DEC-22 · log-do-teste): mvn verify (test + cobertura) e, verde, o newman local.
# O CI roda o mesmo mvn verify no PR para a dev (DEC-276), com a mesma definicao (scripts/teste.env, DEC-286).
#
#   bash testar.sh                      # suite inteira + newman
#   bash testar.sh -Dtest='*Establishment*'   # so as classes que casam + newman
#   bash testar.sh --sem-newman [...]   # so o mvn test
#   bash testar.sh --so-contas          # so as contas (DEC-408): sobe o backend e roda postman/contas.collection.json
#   bash testar.sh --so-essencial       # so o teste de fumaca (DEC-157): sobe o backend e roda postman/essencial.collection.json
#   bash testar.sh --so-codigo          # so o codigo de inicio com a chave ligada (DEC-434): postman/codigo-de-inicio.collection.json
#   bash testar.sh --so-agindo          # so o deixar agindo com a chave ligada (DEC-539): postman/deixar-agindo.collection.json
#   bash testar.sh --so-chaves-ligadas  # so a colecao completa com as chaves de Recursos ligadas, como no staging (DEC-569)
#
# Falhou: o log vai para .logs-teste/<AAAA-MM-DD_HHMMSS>_<mvn|newman>_FALHA.txt — o hook do vupth-docs
# le essa pasta e acorda a sessao do Backend. Verde: apaga as falhas antigas do mesmo tipo.
set -uo pipefail

cd "$(dirname "$0")"

# dev-quebrada-compilacao (22/10): testa uma COPIA LIMPA do que esta no indice do Git (o que vai no commit), nunca a
# pasta de trabalho — arquivo novo sem commit (ou fora do indice) faz o teste passar aqui e quebrar o CI.
# Os logs voltam para a pasta de origem. VUPTH_TESTAR_PASTA=1 testa a pasta como esta.
if [[ -z "${VUPTH_TESTAR_COPIA:-}" && "${VUPTH_TESTAR_PASTA:-0}" != 1 ]]; then
  ORIGEM=$(pwd)
  COPIA=$(mktemp -d "${TMPDIR:-/tmp}/vupth-copia-limpa.XXXXXX") || exit 1 # o /tmp tem cota e enche com o cache dos fronts
  git checkout-index -a --prefix="$COPIA/" || { echo "nao deu para copiar o indice do Git"; rm -rf "$COPIA"; exit 1; }
  RAIZ=$(git rev-parse --show-prefix)
  # as chaves JWT nao vao ao Git (o CI as restaura de secrets): so elas entram na copia, nada mais
  mkdir -p "$COPIA/${RAIZ}src/main/resources/keys"
  cp src/main/resources/keys/*.key "$COPIA/${RAIZ}src/main/resources/keys/" 2>/dev/null
  echo "Testando a copia limpa do indice em $COPIA/$RAIZ (arquivos fora do indice nao entram)"
  # o hash do commit vem da pasta de origem (a copia nao e um repositorio): a marca da fumaca e por commit
  VUPTH_TESTAR_COMMIT=$(git rev-parse --short HEAD 2>/dev/null || echo sem-commit) VUPTH_TESTAR_COPIA="$ORIGEM" bash "$COPIA/${RAIZ}testar.sh" "$@"
  rc=$?
  rm -rf "$COPIA"
  exit $rc
fi
LOGS="${VUPTH_TESTAR_COPIA:-$(pwd)}/.logs-teste"

# teste-igual-ao-github (DEC-286): imagem e limite do banco e o fuso vem da definicao unica (scripts/teste.env), a mesma
# do ci.yml. O PC roda em Sao Paulo; o teste roda em UTC, como as maquinas do GitHub.
set -a
# shellcheck source=scripts/teste.env
. scripts/teste.env
set +a
export TZ="$TESTE_TZ"
PG_ASSINATURA="$TESTE_PG_IMAGE max_connections=$TESTE_PG_MAX_CONNECTIONS TZ=$TESTE_TZ"
mkdir -p "$LOGS"

# fila-de-testes (DEC-36, 11/10): os conteineres que o script sobe saem no fim (parados e removidos), passando ou
# falhando — a memoria volta para a proxima equipe. Os que ja estavam de pe antes ficam.
# Volumes e imagem (31/10, ajuste do Andre): nada novo por rodada. O Postgres de teste usa o volume fixo
# vupth_pg_teste e o compose da copia limpa usa o projeto fixo vupth-teste (reaproveita imagem, cache e volume).
# Os conteineres saem com -v, que so leva o volume anonimo deles: os volumes com nome (teste e dev) ficam; nunca docker volume prune.
# Cache de build (25/12, pedido do Andre): ele crescia a cada rodada e encheu o disco do PC (48 GB). Sai no fim, com a imagem velha
# que a rodada substituiu; o proximo build baixa as dependencias de novo e demora mais.
export COMPOSE_PROJECT_NAME=vupth-teste
CONTEINERES=(vupth_postgres_test vupth_postgres_dev vupth_backend_dev)
JA_DE_PE=$(docker ps --format '{{.Names}}' 2>/dev/null)
derrubar() {
  for c in "${CONTEINERES[@]}"; do
    grep -qx "$c" <<<"$JA_DE_PE" || docker rm -fv "$c" >/dev/null 2>&1
  done
  docker builder prune -af >/dev/null 2>&1
  docker image prune -f --filter "label=com.docker.compose.project=$COMPOSE_PROJECT_NAME" >/dev/null 2>&1
}
trap derrubar EXIT
trap 'exit 130' INT TERM

NEWMAN=1
ESSENCIAL=0
CONTAS=0
CODIGO=0
AGINDO=0
LIGADAS=0
MVN_ARGS=()
for a in "$@"; do
  if [[ "$a" == "--sem-newman" ]]; then NEWMAN=0
  elif [[ "$a" == "--so-essencial" ]]; then ESSENCIAL=1   # so a fumaca (DEC-157): sem mvn, sem a colecao completa
  elif [[ "$a" == "--so-contas" ]]; then CONTAS=1
  elif [[ "$a" == "--so-codigo" ]]; then CODIGO=1
  elif [[ "$a" == "--so-agindo" ]]; then AGINDO=1
  elif [[ "$a" == "--so-chaves-ligadas" ]]; then LIGADAS=1
  else MVN_ARGS+=("$a"); fi
done

# Grava a falha do tipo $1 a partir do log temporario $2.
falhou() {
  local destino="$LOGS/$(date +%Y-%m-%d_%H%M%S)_$1_FALHA.txt"
  mv "$2" "$destino"
  # DEC-98: um resumo curto da falha (so o que quebrou, sem cor), para ler no lugar do log inteiro
  local resumo="${destino%_FALHA.txt}_RESUMO.txt"
  sed 's/\x1b\[[0-9;]*m//g' "$destino" \
    | grep -aE '^\[ERROR\] +[A-Za-z].*(:[0-9]+|Test|FAIL)|Tests run:.*(Failures: [1-9]|Errors: [1-9])|expected|but was|COMPILATION ERROR|cannot find symbol|BUILD FAILURE|assertion|✗|AssertionError' \
    | cut -c1-300 | head -30 > "$resumo"
  echo
  echo "❌ $1 falhou — log em $destino (resumo: $resumo)"
  exit 1
}

# Verde: as falhas antigas do tipo $1 saem da pasta.
passou() {
  rm -f "$LOGS"/*_"$1"_FALHA.txt "$LOGS"/*_"$1"_RESUMO.txt
  echo "✅ $1 verde"
}

if (( ! ESSENCIAL && ! CONTAS && ! CODIGO && ! AGINDO && ! LIGADAS )); then
# --- 1. mvn test (o banco de teste e o container vupth_postgres_test, na 5432) ---
# testar-sem-banco (10/10): o container pode nao existir no PC (so o vupth_postgres_dev, na 5433). Sem ele,
# o mvn caia em "Connection to localhost:5432 refused" e o log parecia falha de codigo. Agora o script cria o
# container quando falta (mesma imagem do dev, os dados do application-test.properties) e espera o banco.
banco() {
  local tmp
  tmp=$(mktemp)
  # Container criado com outra definicao (imagem, limite ou fuso; so valem na criacao): recria — o banco de teste e descartavel.
  if docker inspect vupth_postgres_test >/dev/null 2>&1 \
      && [[ "$(docker inspect -f '{{index .Config.Labels "vupth.teste"}}' vupth_postgres_test 2>/dev/null)" != "$PG_ASSINATURA" ]]; then
    echo "Recriando o vupth_postgres_test com a definicao de scripts/teste.env ($PG_ASSINATURA) ..."
    docker rm -f vupth_postgres_test >/dev/null 2>&1
  fi
  if ! docker inspect vupth_postgres_test >/dev/null 2>&1; then
    echo "Criando o container vupth_postgres_test ($PG_ASSINATURA, porta 5432) ..."
    if ! docker run -d --name vupth_postgres_test --label "vupth.teste=$PG_ASSINATURA" \
        -v vupth_pg_teste:/var/lib/postgresql/data \
        -e POSTGRES_DB="$TESTE_PG_DB" -e POSTGRES_USER="$TESTE_PG_USER" -e POSTGRES_PASSWORD="$TESTE_PG_PASSWORD" \
        -e TZ="$TESTE_TZ" -e PGTZ="$TESTE_TZ" \
        --restart no -p 5432:5432 "$TESTE_PG_IMAGE" -c max_connections="$TESTE_PG_MAX_CONNECTIONS" -c timezone="$TESTE_TZ" >"$tmp" 2>&1; then
      { echo "banco de teste: nao deu para criar o container vupth_postgres_test (a porta 5432 esta ocupada?)"; cat "$tmp"; } > "$tmp.log"
      falhou mvn "$tmp.log"
    fi
  elif ! docker start vupth_postgres_test >"$tmp" 2>&1; then
    { echo "banco de teste: o container vupth_postgres_test existe mas nao iniciou"; cat "$tmp"; } > "$tmp.log"
    falhou mvn "$tmp.log"
  fi
  rm -f "$tmp"
  # -h 127.0.0.1: no primeiro boot o servidor provisorio da imagem so escuta no socket; pela TCP so o definitivo responde
  for _ in $(seq 1 30); do
    if docker exec vupth_postgres_test pg_isready -h 127.0.0.1 -U postgres -d vupth_db_test >/dev/null 2>&1; then
      # lock-velho-do-liquibase (03/11): uma rodada interrompida (TaskStop, Ctrl+C) deixa a trava do Liquibase no volume fixo
      # e a seguinte cai em "Could not acquire change log lock" (248 erros, nada de codigo). So uma rodada usa este banco por vez
      # (fila de testes, DEC-125), entao toda trava achada aqui e velha: solta antes do mvn. A tabela ainda nao existe no primeiro boot.
      docker exec vupth_postgres_test psql -h 127.0.0.1 -U postgres -d vupth_db_test -qtAc \
        "DO \$\$ BEGIN IF to_regclass('public.databasechangeloglock') IS NOT NULL THEN UPDATE databasechangeloglock SET locked = false, lockgranted = NULL, lockedby = NULL WHERE locked; END IF; END \$\$;" \
        >/dev/null 2>&1 || true
      return 0
    fi
    sleep 2
  done
  tmp=$(mktemp)
  { echo "banco de teste: vupth_postgres_test nao respondeu em 60 s"; docker logs --tail 50 vupth_postgres_test 2>&1; } > "$tmp"
  falhou mvn "$tmp"
}
# Queda do banco no meio (30/10: um conferir-limpeza de fora derrubou o container): em vez de seguir com dezenas
# de testes de "conexao recusada", a vigia confere o banco a cada 10 s e interrompe o mvn com a mensagem clara.
banco_vivo() { docker exec vupth_postgres_test pg_isready -h 127.0.0.1 -U postgres -d vupth_db_test >/dev/null 2>&1; }
caiu() {
  local tmp
  tmp=$(mktemp)
  echo "Postgres de teste caiu (vupth_postgres_test parou de responder durante o $1). Nao e falha de codigo: rode de novo." > "$tmp"
  falhou "$2" "$tmp"
}
banco
tmp=$(mktemp)
# clean (10/10): o target/ pode ter classe compilada no meio de uma edicao — mais nova que o fonte, com o
# codigo velho — e o Maven responde "Nothing to compile" e testa o codigo errado. Sempre do zero.
queda=$(mktemp)
( while sleep 10; do
    banco_vivo || { sleep 3; banco_vivo || { echo caiu > "$queda"; pkill -TERM -f "[m]vn.*clean (test|verify)|[m]aven.*clean (test|verify)" ; break; }; }
  done ) &
vigia=$!
# ci-mais-rapido (BAK-13): a suite inteira roda o verify (mvn test + o jacoco:check, DEC-7), o mesmo que o CI rodava
# na dev e deixou de rodar. Com filtro (-Dtest=...) fica o test: a cobertura de uma parte reprovaria o check a toa.
if (( ${#MVN_ARGS[@]} )); then MVN_GOAL=test; else MVN_GOAL=verify; fi
mvn clean "$MVN_GOAL" "${MVN_ARGS[@]}" 2>&1 | tee "$tmp"
mvn_ok=${PIPESTATUS[0]}
kill "$vigia" 2>/dev/null
if [[ -s "$queda" ]]; then rm -f "$queda"; caiu mvn mvn; fi
rm -f "$queda"
[[ $mvn_ok -eq 0 ]] || falhou mvn "$tmp"
rm -f "$tmp"
passou mvn

fi

(( NEWMAN )) || exit 0

(( CONTAS || CODIGO || AGINDO || LIGADAS )) || banco_vivo || caiu mvn newman
# --- 2. newman local: refaz a imagem do backend_dev com o codigo da pasta e espera o readiness ---
docker compose -f docker-compose.dev.yml -f docker-compose.contas.yml up -d --build backend || { echo "❌ docker compose nao subiu o backend_dev"; exit 1; }

# /actuator/health, nao o /readiness: os probes so estao ligados no staging; no dev o /readiness da 404.
esperar_backend() {
  echo "Esperando http://localhost:8080/actuator/health ..."
  pronto=0
  for _ in $(seq 1 60); do
    if curl -fs http://localhost:8080/actuator/health 2>/dev/null | grep -q '"UP"'; then pronto=1; break; fi
    sleep 5
  done
  if (( ! pronto )); then
    local tmp; tmp=$(mktemp)
    { echo "backend_dev nao ficou UP em 5 min"; docker logs --tail 200 vupth_backend_dev 2>&1; } > "$tmp"
    falhou newman "$tmp"
  fi
}
esperar_backend

# O newman esta no node do nvm (v22); no shell sem o nvm carregado, usa o binario direto.
if ! command -v newman >/dev/null 2>&1; then
  export PATH="$HOME/.nvm/versions/node/v22.23.1/bin:$PATH"
fi

# --- 5. contas (conta-bate-por-teste, DEC-408): multa, cupom, divida e abatimento, pelo app e por fora, com o Asaas falso.
# O Asaas so fica ligado (no banco do testar.sh) enquanto as contas rodam; a regressao roda com ele desligado.
contas() {
  local tmp ok falso sql=(docker exec -i vupth_postgres_dev psql -q -v ON_ERROR_STOP=1 -U postgres -d vupth_db_dev)
  tmp=$(mktemp)
  python3 scripts/asaas-falso.py 9099 & falso=$!
  if "${sql[@]}" < scripts/contas-ligar.sql >"$tmp" 2>&1; then
    newman run postman/contas.collection.json -d postman/contas.json --env-var "base_url=http://localhost:8080" --reporters cli 2>&1 | tee "$tmp"
    ok=${PIPESTATUS[0]}
  else
    ok=1
  fi
  "${sql[@]}" < scripts/contas-desligar.sql
  kill "$falso" 2>/dev/null
  [[ $ok -eq 0 ]] || falhou contas "$tmp"
  rm -f "$tmp"
  passou contas
}
(( CONTAS )) && { contas; exit 0; }

# --- 5b. deixar agindo com a chave ligada no banco do testar.sh (DEC-539); a regressao roda com ela desligada.
agindo() {
  local tmp ok chave=(docker exec -i vupth_postgres_dev psql -q -v ON_ERROR_STOP=1 -U postgres -d vupth_db_dev)
  tmp=$(mktemp)
  "${chave[@]}" -v ligada=true < scripts/deixar-agindo-chave.sql >"$tmp" 2>&1 || falhou agindo "$tmp"
  newman run postman/deixar-agindo.collection.json --env-var "base_url=http://localhost:8080" --reporters cli 2>&1 | tee "$tmp"
  ok=${PIPESTATUS[0]}
  "${chave[@]}" -v ligada=false < scripts/deixar-agindo-chave.sql
  [[ $ok -eq 0 ]] || falhou agindo "$tmp"
  rm -f "$tmp"
  passou agindo
}
(( AGINDO )) && { agindo; exit 0; }

# --- 5c. a colecao do staging com as chaves de Recursos ligadas (DEC-569): o Newman pos-deploy nao pode depender de elas estarem
# desligadas, senao ligar uma no Painel derruba (rollback) o proximo deploy. So a pedido: a suite completa roda com elas desligadas.
chaves_ligadas() {
  local tmp ok chave=(docker exec -i vupth_postgres_dev psql -q -v ON_ERROR_STOP=1 -U postgres -d vupth_db_dev)
  tmp=$(mktemp)
  "${chave[@]}" -v ligada=true < scripts/chaves-de-recursos.sql >"$tmp" 2>&1 || falhou chaves "$tmp"
  newman run postman/collection.json --env-var "base_url=http://localhost:8080" --reporters cli 2>&1 | tee "$tmp"
  ok=${PIPESTATUS[0]}
  "${chave[@]}" -v ligada=false < scripts/chaves-de-recursos.sql
  [[ $ok -eq 0 ]] || falhou chaves "$tmp"
  rm -f "$tmp"
  passou chaves
}
(( LIGADAS )) && { chaves_ligadas; exit 0; }

# --- 6. codigo de inicio com a chave ligada (DEC-434/435): reinicia o backend_dev com VUPTH_STARTCODE_REQUIRED=true.
# Roda por ultimo: a regressao acima prova a chave desligada, e o conteiner sai no fim (derrubar).
codigo() {
  local tmp
  docker compose -f docker-compose.dev.yml -f docker-compose.contas.yml -f docker-compose.codigo-de-inicio.yml up -d backend \
    || { echo "❌ docker compose nao reiniciou o backend_dev com a chave ligada"; exit 1; }
  esperar_backend
  tmp=$(mktemp)
  docker exec -i vupth_postgres_dev psql -q -v ON_ERROR_STOP=1 -U postgres -d vupth_db_dev < scripts/codigo-cupom.sql >"$tmp" 2>&1 \
    || falhou codigo "$tmp"
  newman run postman/codigo-de-inicio.collection.json --env-var "base_url=http://localhost:8080" --reporters cli 2>&1 | tee "$tmp"
  [[ ${PIPESTATUS[0]} -eq 0 ]] || falhou codigo "$tmp"
  rm -f "$tmp"
  passou codigo
}
(( CODIGO )) && { codigo; exit 0; }

# --- 3. teste de fumaca (DEC-157): o portao. Cadastro, loja, fila, pagamento manual e limpeza das contas fumaca-*.
# Sem dinheiro real e sem gateway. Teto de 5 min (reprova); verde vale por commit (.logs-teste/fumaca_<commit>.ok).
# Falhou: nada mais roda (a regressao completa abaixo nao comeca).
commit="${VUPTH_TESTAR_COMMIT:-$(git rev-parse --short HEAD 2>/dev/null || echo sem-commit)}"
tmp=$(mktemp)
timeout 300 newman run postman/essencial.collection.json --env-var "base_url=http://localhost:8080" --reporters cli 2>&1 | tee "$tmp"
fumaca_ok=${PIPESTATUS[0]}
if [[ $fumaca_ok -eq 0 ]]; then
  : > "$LOGS/fumaca_${commit}.ok"
  echo "✅ fumaca verde no commit $commit"
else
  echo "⛔ fumaca reprovou no commit $commit — a regressao nao roda"
  falhou newman "$tmp"
fi
rm -f "$tmp"
(( ESSENCIAL )) && { passou newman; exit 0; }

# --- 4. regressao: a colecao completa. Recusa rodar sem a fumaca verde deste commit.
[[ -e "$LOGS/fumaca_${commit}.ok" ]] || { echo "⛔ sem fumaca verde neste commit — regressao recusada"; exit 1; }
tmp=$(mktemp)
newman run postman/collection.json --env-var "base_url=http://localhost:8080" --reporters cli 2>&1 | tee "$tmp"
[[ ${PIPESTATUS[0]} -eq 0 ]] || falhou newman "$tmp"
rm -f "$tmp"
passou newman
contas
agindo
codigo
