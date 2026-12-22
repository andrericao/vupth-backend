# Casos de teste — agenda e solicitação (DEC-446)

Recurso: o cliente marca direto num dia liberado e solicita num dia não liberado; o profissional aceita ou deixa vencer.
Rotas: `GET /attendances/intentions/professional/{id}` (agenda pública), `GET /professional/me/agenda`,
`POST /attendances/intentions` (marcar), `POST /attendances/cut-requests` (solicitar ou pedir corte),
`PATCH /attendances/cut-requests/{id}/accept`, `POST /professional/me/hours/open`, `PUT /professional/me/hours/weekly`.
Regras: DEC-302, DEC-130 (substituída), DEC-456, DEC-458, DEC-459, DEC-460, abrir-dia-sem-semana.

Colunas: **U** = unidade, **I** = integração (mvn), **N** = Newman (`postman/collection.json`). ✅ coberto, ❌ falta,
⏸ espera a decisão, — não se aplica.

## Dia liberado (`agenda_released`)

| # | Caso | U | I | N |
|---|---|---|---|---|
| 1 | Semana montada, dia aberto nela: liberado | ✅ `ProfessionalAgendaReleasedTest`* | ✅ `OpenDayWithoutWeekIntegrationTest` (montou a semana) | ✅ `08q` |
| 2 | Semana montada, dia fechado nela: não liberado; `store_open=true` | ✅ `ProfessionalAgendaReleasedTest`* | ✅ `ScheduleRequestIntegrationTest` (agenda pública) | ✅ `08q` |
| 3 | Sem semana: dia aberto à mão não é liberado (só solicita) | — | ✅ `OpenDayWithoutWeekIntegrationTest` | ❌ |
| 4 | Sem semana, hoje com a loja aberta: liberado (DEC-456) | ✅ `ProfessionalAgendaReleasedTest`* | ✅ `OpenDayWithoutWeekIntegrationTest.storeOpenTodayReleasesToday`* | ✅ `DEC-456: loja aberta hoje`* |
| 5 | Sem semana, amanhã com a loja aberta hoje: não liberado | ✅ * | ✅ * | ✅ * |
| 6 | Sem semana, hoje com a loja fechada: não liberado | ✅ * | ✅ * | ❌ |
| 7 | Semana montada, hoje fechado nela, loja aberta: segue não liberado (DEC-458) | ✅ * | ❌ | ❌ |
| 8 | Liberar dia além de 30 dias (DEC-130 substituída) | — | ✅ `AgendaReleasedAndRequestIntegrationTest` | ❌ |
| 9 | Dia de folga com campo próprio na agenda pública (`day_off`, pedido do Client) | ⏸ | ⏸ | ⏸ |

\* no PR de `abrir-loja-libera-o-dia` (DEC-456), ainda não mergeado.

## Marcar direto (`POST /attendances/intentions`)

| # | Caso | U | I | N |
|---|---|---|---|---|
| 10 | Dia liberado, dentro do horário dele: 201 | — | ✅ `ProfessionalHoursIntegrationTest` | ✅ `08m setup: cria intencao` |
| 11 | Fora do horário dele (loja aberta): 422 `INTENTION_OUTSIDE_PROFESSIONAL_HOURS` | — | ✅ `ProfessionalHoursIntegrationTest` | ❌ |
| 12 | Sem semana, dia não liberado: 422 (só solicita) | — | ✅ `OpenDayWithoutWeekIntegrationTest` | ❌ |
| 13 | Sem semana, hoje com a loja aberta: 201 (DEC-456) | — | ✅ * | ❌ |
| 14 | Data com folga marcada (exceção fechada): 422 | — | ✅ `ProfessionalHoursIntegrationTest` | ❌ |
| 15 | Não cabe antes do fechamento: 409 `PROFESSIONAL_AGENDA_FULL` | — | ✅ | ✅ |

## Solicitar (`POST /attendances/cut-requests` com `desiredTime`)

| # | Caso | U | I | N |
|---|---|---|---|---|
| 16 | Dia não liberado: nasce `agenda_requested=true` e entra na lista do profissional | — | ✅ `ScheduleRequestIntegrationTest` | ✅ `08q` |
| 17 | Dia liberado: não vira solicitação (`agenda_requested=false`) (DEC-460) | — | ✅ `ScheduleRequestIntegrationTest` (“dia aberto, não”) | ✅ `08q` |
| 18 | Dia liberado com horário: recusar com 422 `CUT_REQUEST_DAY_RELEASED` (DEC-460) | ⏸ | ⏸ | ⏸ |
| 19 | Folga (dia fechado na semana): recusar com 422 `CUT_REQUEST_DAY_OFF`, salvo hoje com a loja aberta (DEC-459) | ⏸ | ⏸ | ⏸ |
| 20 | Cruzamento de até 10 min ajusta o de quem pediu depois; acima, 409 `AGENDA_SLOT_REQUESTED` | — | ✅ `AgendaReleasedAndRequestIntegrationTest` | ❌ |
| 21 | Cliente cancela o aguardando sem multa; outro cliente não cancela | — | ✅ `AgendaReleasedAndRequestIntegrationTest` | ❌ |
| 22 | Horário no passado: 422 | — | ✅ `CutRequestCreateIntegrationTest` | ❌ |
| 23 | O próprio profissional: 422 `SELF_BOOKING_NOT_ALLOWED` | — | ✅ `SelfBookingIntegrationTest` | ✅ |
| 24 | Só agenda: 409 `PROFESSIONAL_AGENDA_ONLY` | — | ✅ `OperationModeIntegrationTest` | ❌ |
| 25 | Termos não lidos, pagamento pendente: 409 | — | ✅ `TermsPendingIntegrationTest`, `PaymentIntegrationTest` | ❌ |

## Aceitar e vencer

| # | Caso | U | I | N |
|---|---|---|---|---|
| 26 | Aceitar abre o dia, vira agendamento (INTENTION) e os outros pedidos do dia entram juntos | — | ✅ `ScheduleRequestIntegrationTest` | ✅ `08q` (abre o dia) |
| 27 | A prévia mostra quem entra; o recusado no corpo sai recusado | — | ✅ `AgendaReleasedAndRequestIntegrationTest` | ❌ |
| 28 | O profissional abre o dia sem aceitar: o pedido vence e o cliente marca direto | — | ✅ `ScheduleRequestIntegrationTest` | ❌ |
| 29 | Vence no horário pedido | — | ✅ `CutRequestCreateIntegrationTest`, `CutRequestExpiryIntegrationTest` | ✅ |
| 30 | Aceitar fora do expediente da loja: 422, e o pedido segue PENDING | — | ✅ `CutRequestAcceptRefuseIntegrationTest` | ❌ |
| 31 | Aviso diário: pedido para daqui a 3 dias conta em `pending_soon` | — | ✅ `AgendaReleasedAndRequestIntegrationTest` | ✅ (só o 200/403) |

## Lacunas (o que este item acrescenta)

- **Newman da solicitação (casos 1, 2, 16, 17, 26):** nenhum passo fazia o caminho “dia fechado → solicitar → aceitar
  abre o dia”. Entrou a pasta `08q - solicitar agendamento` no `collection.json`.
- **Integração do caso 7** (semana montada, hoje fechado, loja aberta): entra junto do PR da DEC-456.
- **Casos 9, 18 e 19:** esperam a resposta do André (DEC-459 A ou B; DEC-460, recusar com horário).
