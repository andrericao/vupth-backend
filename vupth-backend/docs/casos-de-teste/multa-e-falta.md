# Casos de teste — multa e falta (DEC-446)

Recurso: o cliente que sai tarde da fila, cancela perto do horário ou soma três atrasos ganha uma multa; ela entra no
próximo corte ou é paga avulsa; o cliente pode contestar. Três faltas ligam o pagamento adiantado no agendamento.
Rotas: `PUT /attendances/{id}/cancel`, `DELETE /attendances/{id}/leave-queue`, `GET /client-queue/{id}/wait-time`
(multa de agora), `PATCH /attendances/{id}/late|undo-late`, `GET /clients/me/pending-penalties`, `POST /clients/me/penalties/pay`,
`POST /admin/penalty-payments/{id}/paid`, `POST /clients/me/penalties/{id}/contest`, `GET /clients/me/absences`,
`GET /admin/multas`, `/admin/multas-contestadas`.
Regras: multa de saída (tolerância de 5 ou 10 min; R$ 5 ou R$ 3 pelo tempo que falta), ciência obrigatória, três atrasos
(Andre 26/09), primeiro atendimento isento (DEC-104), DEC-314 (tolerância depois do aceite), limite de multas, três faltas
pagam adiantado, multa contestável (F5), pagar-multa-avulso.

Colunas: **U** = unidade, **I** = integração (mvn), **N** = Newman (`postman/collection.json`). ✅ coberto, ❌ falta,
— não se aplica (depende de minutos de espera ou do relógio, que o Newman não simula).

## Sair da fila e cancelar

| # | Caso | U | I | N |
|---|---|---|---|---|
| 1 | Dentro da tolerância, sair é de graça: o wait-time diz até quando e mostra 0.00 | ✅ `ExitPenaltyRuleTest` | ✅ `LateCancelPenaltyIntegrationTest` | — |
| 2 | Vencida a tolerância, o wait-time mostra o valor antes da saída, o mesmo que é cobrado | — | ✅ `LateCancelPenaltyIntegrationTest` | — |
| 3 | Cancelar ou sair (leave-queue) depois da tolerância com a vez a menos de 1 h: multa de R$ 5; com 1 h ou mais, não | ✅ `ExitPenaltyRuleTest` | ✅ `LateCancelPenaltyIntegrationTest` | ✅ `08f` |
| 4 | Ciência obrigatória: sem o “Sim”, 409 com o valor; confirmar valor menor que o de agora, 409 de novo; com o “Sim”, a multa guarda o instante | — | ✅ `LateCancelPenaltyIntegrationTest` | — |
| 5 | Cancelamentos tardios reincidentes: uma multa cada | — | ✅ `LateCancelPenaltyIntegrationTest` | — |
| 6 | Cliente cancela SCHEDULED; em atendimento 403; sem token 401 | — | ✅ `AttendanceIntegrationTest` | ✅ `09`, `error tests` |

## Cancelar um agendamento

| # | Caso | U | I | N |
|---|---|---|---|---|
| 7 | 1 h ou mais do horário: cancela sem multa e sem confirmação; sem horário nenhum, também | ✅ `IntentionCancelPenaltyTest` | — | ✅ `08j` |
| 8 | Menos de 1 h sem confirmar: 409 com R$ 3,00; 30 min ou menos confirmando R$ 3: 409 com R$ 5; confirmando R$ 5, cancela e registra `LATE_CANCEL` | ✅ `IntentionCancelPenaltyTest` | — | — |
| 9 | DEC-314: depois do aceite vale a tolerância (5 min, ou 10 se faltavam 45 min); horário já passado conta 0 min | ✅ `IntentionCancelPenaltyTest` | — | — |
| 10 | Primeiro atendimento (DEC-104): sem multa mesmo perto do horário; um FINALIZADO tira a isenção, um removido não | ✅ `IntentionCancelPenaltyTest` | ✅ `FirstAttendanceExemptionIntegrationTest` | — |

## Três atrasos

| # | Caso | U | I | N |
|---|---|---|---|---|
| 11 | Marcado atrasado antes do prometido + 5 min: cai de posição, mas não conta | ✅ `LateArrivalServiceTest` | ✅ `LateCountIntegrationTest` | ✅ `08c` |
| 12 | Depois da tolerância conta, e o cliente é avisado; o wait-time e o perfil mostram quantos já tem | ✅ `LateArrivalServiceTest` | ✅ `LateCountIntegrationTest` | ✅ `08g` (contador) |
| 13 | A vez atrasou por causa da fila, ou chegou cedo: só conta depois da promessa | ✅ `LateArrivalServiceTest` | — | — |
| 14 | Desfazer o atraso desconta só o que contou; com a multa ainda não cobrada, ela sai e o contador volta a 2 | ✅ `LateArrivalServiceTest` | ✅ `LateCountIntegrationTest` | ✅ `08c` |
| 15 | O 3º atraso, somando cortes, vira multa de R$ 5,00 pendente, zera o contador e manda o cliente ao fim da fila | ✅ `LateArrivalServiceTest` | ✅ `LateCountIntegrationTest` | — |
| 16 | Convidado (sem conta) não tem contador | ✅ `LateArrivalServiceTest` | — | — |
| 17 | A falta só pode ser marcada 10 min depois da hora comunicada | ✅ `LateArrivalServiceTest` | ✅ `NoShowEscalationIntegrationTest` | ✅ `08g` |

## Pagar a multa

| # | Caso | U | I | N |
|---|---|---|---|---|
| 18 | Multas pendentes: o que conta, o que já está em cobrança ou paga, e a origem | ✅ `ClientPenaltyServiceBranchesTest` | — | ✅ `07` (D4) |
| 19 | Na entrada na fila o atendimento carrega as multas pendentes e solta o pagamento avulso vencido | ✅ `ClientPenaltyServiceBranchesTest` | — | — |
| 20 | Pagar avulso: nada a pagar 409; um Pix do app com a soma, valendo 24 h; não cobra de novo; o Painel confirma; vencido volta a pendente | ✅ `PenaltyPaymentServiceTest` | ✅ `PenaltyPaymentIntegrationTest` | — |
| 21 | Só o cliente paga; outro papel 403; o Painel confirmar com token de cliente 403 | — | ✅ `PenaltyPaymentIntegrationTest` | ✅ `07` |
| 22 | Sem a chave Pix do app: 503 `PENALTY_PIX_NOT_CONFIGURED`; na fase de testes sem gateway, 409 `PENALTY_PAY_DISABLED` | ✅ `PenaltyPaymentServiceTest` | — | — |
| 23 | Confirmar o pagamento de uma multa de atraso zera o contador | ✅ `PenaltyPaymentServiceTest` | — | — |
| 24 | Limite: 0 e 1 multa passam; 2 barram com o corpo; o Pix vigente conta; a confirmação libera; vencido volta a contar | — | ✅ `PenaltyLimitIntegrationTest` | — |
| 29 | Asaas ligado sem o SPLIT_PIX: quem é barrado pelo limite consegue pagar; sem a chave Pix do app o limite não barra | ✅ `ClientPenaltyLimitModeTest` | ✅ `PenaltyLimitWithGatewayIntegrationTest` | — |

## Contestar

| # | Caso | U | I | N |
|---|---|---|---|---|
| 25 | Contestar: sai do total; 2ª vez 409; sem motivo 422; de outro cliente ou inexistente 404; vencida 409; o admin mantém ou anula | — | ✅ `PenaltyContestIntegrationTest` | ✅ `30` (404, 422) |
| 26 | Contestar o “não recebi”: na fila 409; outro usuário 403; com PDF manda e-mail e desbloqueia; o “Recebi” encerra; executável ou mais de 10 MB 422 | — | ✅ `NotReceivedContestIntegrationTest` | — |

## Três faltas e o Painel

| # | Caso | U | I | N |
|---|---|---|---|---|
| 27 | A ocorrência é gravada uma vez por atendimento e tipo; a 3ª, em 90 dias, liga o pagamento adiantado; um corte pago zera | ✅ `ClientAbsenceServiceTest` | ✅ `AbsenceIntegrationTest` | ✅ `26` (401 sem token) |
| 28 | O Painel lista as multas por tipo e busca pelo cliente; tipo inválido 400; quem não é admin 403 | — | ✅ `AdminFineIntegrationTest` | ✅ `26` (403) |

## Lacunas

- **Nenhum caso sem teste de máquina.**
- **Sem Newman:** os casos que pedem minutos de espera (tolerância, 30 min, 1 h, o 3º atraso, as 24 h do Pix) e os que
  pedem a chave Pix do app ou o Painel com ADMIN. A integração usa relógio controlado e cobre esses caminhos.
