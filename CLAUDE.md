# VUPTH — Backend

Regras das equipes (DEC-28): ler `../vupth-docs/regras/CLAUDE-equipes.md`. Na nuvem, clonar o vupth-docs ao lado deste repositório.

## Regras deste repositório

- Teste antes do push: `bash vupth-backend/testar.sh` (mvn test e, verde, o newman local no Docker). A falha fica em `vupth-backend/.logs-teste/` (fora do Git).
- Medições do staging (DEC-285): `bash vupth-backend/scripts/medir-staging.sh <db-latency|historico> [--simular]` — só o staging, login pedido na hora.
- Push na `main` recusado pelo `.githooks/pre-push` (DEC-284). Ativar uma vez: `git config core.hooksPath .githooks`. Teste: `bash .githooks/test-pre-push.sh`. Nunca `--no-verify`.
- Git flow: trabalho na `dev` (ou na `cloud`, na nuvem); o PR para a `main` é do André.
