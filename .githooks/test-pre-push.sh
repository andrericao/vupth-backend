#!/usr/bin/env bash
# Teste do pre-push (DEC-284): main recusada (sozinha ou junto com outra ref); dev, branch e entrada vazia passam.
# Rodar: bash .githooks/test-pre-push.sh
set -u
hook="$(dirname "$0")/pre-push"
z=0000000000000000000000000000000000000000
a=1111111111111111111111111111111111111111
falhas=0

caso() { # <esperado 0|1> <descricao> <entrada>
  printf '%b' "$3" | bash "$hook" origin git@github.com:x/y.git >/dev/null 2>&1
  local obtido=$?
  [[ "$obtido" -ne 0 ]] && obtido=1
  if [[ "$obtido" == "$1" ]]; then echo "ok   - $2"; else echo "FAIL - $2 (esperado $1, veio $obtido)"; falhas=$((falhas+1)); fi
}

caso 1 "push na main"                 "refs/heads/dev $a refs/heads/main $z\n"
caso 1 "dev:main (outra ref local)"   "refs/heads/feat/x $a refs/heads/main $a\n"
caso 1 "dev e main no mesmo push"     "refs/heads/dev $a refs/heads/dev $z\nrefs/heads/main $a refs/heads/main $z\n"
caso 1 "apagar a main"                "(delete) $z refs/heads/main $a\n"
caso 0 "push na dev"                  "refs/heads/dev $a refs/heads/dev $z\n"
caso 0 "push de branch de item"       "refs/heads/feat/x $a refs/heads/feat/x $z\n"
caso 0 "branch com main no nome"      "refs/heads/fix/main-x $a refs/heads/fix/main-x $z\n"
caso 0 "nada a enviar"                ""

printf '%b' "refs/heads/dev $a refs/heads/main $z\n" | bash "$hook" origin u 2>&1 >/dev/null | grep -q "a main só recebe por PR do André" \
  && echo "ok   - mensagem" || { echo "FAIL - mensagem"; falhas=$((falhas+1)); }

[[ "$falhas" -eq 0 ]] && echo "verde" || { echo "$falhas falha(s)"; exit 1; }
