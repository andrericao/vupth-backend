# Casos de teste — agenda e solicitação (DEC-446)

Recurso: o cliente marca direto num dia liberado e solicita num dia não liberado; o profissional aceita ou deixa vencer.
Rotas: `GET /attendances/intentions/professional/{id}` (agenda pública), `GET /professional/me/agenda`,
`POST /attendances/intentions` (marcar), `POST /attendances/cut-requests` (solicitar ou pedir corte),
`PATCH /attendances/cut-requests/{id}/accept`, `POST /professional/me/hours/open`, `PUT /professional/me/hours/weekly`.
Regras: DEC-302 (alterada pela DEC-461), DEC-130 (substituída), DEC-456, DEC-458, DEC-460, DEC-461 (folga, opção A),
abrir-dia-sem-semana. “Solicitar” só existe para quem não montou a semana.

Colunas: **U** = unidade, **I** = integração (mvn), **N** = Newman (`postman/collection.json`). ✅ coberto, ❌ falta,
⏸ espera a decisão, — não se aplica.

## Dia liberado (`agenda_released`)

| # | Caso | U | I | N |
|---|---|---|---|---|
| 1 | Semana montada, dia aberto nela: liberado | ✅ `ProfessionalAgendaReleasedTest`* | ✅ `OpenDayWithoutWeekIntegrationTest` (montou a semana) | ✅ pasta `20` |
| 2 | Semana montada, dia fechado nela (folga): não liberado; `closed`, `store_open`, `day_off=true` | ✅ `ProfessionalAgendaReleasedTest`* | ✅ `ScheduleRequestIntegrationTest` (agenda pública) | ✅ pasta `20` |
| 3 | Sem semana: dia futuro não liberado, sem folga (só solicita) | — | ✅ `OpenDayWithoutWeekIntegrationTest`, `ScheduleRequestIntegrationTest` | ✅ `08q` |
| 4 | Sem semana, hoje com a loja aberta: liberado (DEC-456) | ✅ `ProfessionalAgendaReleasedTest`* | ✅ `OpenDayWithoutWeekIntegrationTest.storeOpenTodayReleasesToday`* | ✅ `DEC-456: loja aberta hoje`* |
| 5 | Sem semana, amanhã com a loja aberta hoje: não liberado | ✅ * | ✅ * | ✅ * |
| 6 | Sem semana, hoje com a loja fechada: não liberado | ✅ * | ✅ * | ❌ |
| 7 | Semana montada, hoje fechado nela, loja aberta: segue não liberado (DEC-458) | ✅ * | ❌ | ❌ |
| 8 | Liberar dia além de 30 dias (DEC-130 substituída) | — | ✅ `AgendaReleasedAndRequestIntegrationTest` | ❌ |
| 9 | `day_off` na agenda pública: falso hoje com a loja aberta (DEC-456) | ✅ `CutRequestDayRuleTest`† | ✅ `ScheduleRequestIntegrationTest`† | ✅ pasta `20`† |

\* no PR #208 (`abrir-loja-libera-o-dia`, DEC-456). † no PR de `folga-sem-solicitacao` (DEC-460, DEC-461).

## Marcar direto (`POST /attendances/intentions`)

| # | Caso | U | I | N |
|---|---|---|---|---|
| 10 | Dia liberado, dentro do horário dele: 201 | — | ✅ `ProfessionalHoursIntegrationTest` | ✅ `08m setup: cria intencao` |
| 11 | Fora do horário dele (loja aberta): 422 `INTENTION_OUTSIDE_PROFESSIONAL_HOURS` | — | ✅ `ProfessionalHoursIntegrationTest` | ❌ |
| 12 | Sem semana, dia não liberado: 422 (só solicita) | — | ✅ `OpenDayWithoutWeekIntegrationTest` | ❌ |
| 13 | Sem semana, hoje com a loja aberta: 201 (DEC-456) | — | ✅ * | ❌ |
| 14 | Data com folga marcada (exceção fechada): 422 | — | ✅ `ProfessionalHoursIntegrationTest` | ❌ |
| 15 | Não cabe antes do fechamento: 409 `PROFESSIONAL_AGENDA_FULL` | — | ✅ | ✅ |
| 32 | Agendar ou remarcar num horário que invade outro, de cliente ou marcado pelo profissional: 409 `AGENDA_SLOT_TAKEN`, sem empurrar; colado vale; dois no mesmo instante, um 201 e um 409 (DEC-492) | — | ✅ `AgendaSlotTakenIntegrationTest` | ✅ `08j` |

## Solicitar (`POST /attendances/cut-requests` com `desiredTime`)

| # | Caso | U | I | N |
|---|---|---|---|---|
| 16 | Sem semana, dia não liberado: nasce `agenda_requested=true` e entra na lista do profissional | — | ✅ `ScheduleRequestIntegrationTest` | ✅ `08q` |
| 17 | Dia liberado (pela semana, à mão ou loja aberta hoje): 422 `CUT_REQUEST_DAY_RELEASED` (DEC-460) | ✅ `CutRequestDayRuleTest`† | ✅ `ScheduleRequestIntegrationTest`† | ✅ pasta `20`† |
| 18 | Sem horário (“assim que abrir”): segue em qualquer dia; o encaixe tem rota própria | ✅ `CutRequestDayRuleTest`† | ✅ `CutRequestCreateIntegrationTest` | ✅ `08l` |
| 19 | Folga (dia fechado na semana): 422 `CUT_REQUEST_DAY_OFF`, salvo hoje com a loja aberta (DEC-461) | ✅ `CutRequestDayRuleTest`† | ✅ `ScheduleRequestIntegrationTest`† | ✅ pasta `20`† |
| 20 | Cruzamento de até 10 min ajusta o de quem pediu depois; acima, 409 `AGENDA_SLOT_REQUESTED` | — | ✅ `AgendaReleasedAndRequestIntegrationTest` | ❌ |
| 21 | Cliente cancela o aguardando sem multa; outro cliente não cancela | — | ✅ `AgendaReleasedAndRequestIntegrationTest` | ❌ |
| 22 | Horário no passado: 422 | — | ✅ `CutRequestCreateIntegrationTest` | ❌ |
| 23 | O próprio profissional: 422 `SELF_BOOKING_NOT_ALLOWED` | — | ✅ `SelfBookingIntegrationTest` | ✅ |
| 24 | Só agenda: 409 `PROFESSIONAL_AGENDA_ONLY` | — | ✅ `OperationModeIntegrationTest` | ❌ |
| 25 | Termos não lidos, pagamento pendente: 409 | — | ✅ `TermsPendingIntegrationTest`, `PaymentIntegrationTest` | ❌ |

## Aceitar e vencer

| # | Caso | U | I | N |
|---|---|---|---|---|
| 26 | Aceitar vira agendamento (INTENTION) e os outros pedidos do dia entram juntos | — | ✅ `ScheduleRequestIntegrationTest` | ✅ `08q` |
| 27 | A prévia mostra quem entra; o recusado no corpo sai recusado | — | ✅ `AgendaReleasedAndRequestIntegrationTest` | ❌ |
| 28 | Sem semana, ele monta a semana sem aceitar: o pedido do dia que abriu vence | — | ✅ `ScheduleRequestIntegrationTest` | ❌ |
| 29 | Vence no horário pedido | — | ✅ `CutRequestCreateIntegrationTest`, `CutRequestExpiryIntegrationTest` | ✅ |
| 30 | Aceitar fora do expediente da loja: 422, e o pedido segue PENDING | — | ✅ `CutRequestAcceptRefuseIntegrationTest` | ❌ |
| 31 | Aviso diário: pedido para daqui a 3 dias conta em `pending_soon` | — | ✅ `AgendaReleasedAndRequestIntegrationTest` | ✅ (só o 200/403) |

## Lacunas (o que este item acrescenta)

- **Newman da solicitação (casos 3, 16, 26):** nenhum passo fazia o caminho “sem semana → solicitar → aceitar”. Entrou
  a pasta `08q` no `collection.json`. Os casos da folga e do dia liberado (2, 9, 17, 19) entraram na pasta `20`, no PR da folga.
- **Integração do caso 7** (semana montada, hoje fechado, loja aberta): falta.
- **Fora daqui (limpeza do 🧪 Teste):** `balanco-por-campanha`, `lista-de-premios-no-painel` e `artigo-do-recurso-no-suporte`
  ainda não têm teste de máquina; entram no próximo recurso.
