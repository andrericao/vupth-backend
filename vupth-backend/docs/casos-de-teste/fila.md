# Casos de teste — fila (DEC-446)

Recurso: o cliente entra na fila do profissional, acompanha a vez e é atendido; o profissional abre e fecha a fila, marca
atraso e falta; os clientes trocam de lugar.
Rotas: `POST /attendances` (entrar), `GET /client-queue/{professionalId}/queue`, `GET /client-queue/{attendanceId}/wait-time`,
`PATCH /professional/me/accepting-new`, `PATCH /attendances/{id}/late|undo-late|no-show|start`,
`DELETE /professional-queue/{id}/remove`, `POST /attendances/{id}/accept-earlier-turn`, as trocas (`/queue-swaps`, `/swap-offers`).
Regras: duplo ingresso (#38), fila fechada drena (S1a), entra no fim, vez adiantada, falta-vira-atraso (DEC-86), multa de
saída, troca de posição e oferta aberta (DEC-282, DEC-289, DEC-294).

Colunas: **U** = unidade, **I** = integração (mvn), **N** = Newman (`postman/collection.json`). ✅ coberto, ❌ falta,
— não se aplica (depende do relógio ou de muitos minutos de espera, que o Newman não simula).

## Entrar e ver a fila

| # | Caso | U | I | N |
|---|---|---|---|---|
| 1 | Entra na fila: 201 SCHEDULED | — | ✅ `AttendanceIntegrationTest` | ✅ pasta `07` |
| 2 | Quem entra vai para o fim, na ordem de chegada; a resposta traz a previsão do fim da fila | — | ✅ `EnqueueAtEndIntegrationTest` | — |
| 3 | O cliente vê a fila (tamanho e espera) e o seu tempo de espera; sem token 401; inexistente 404 | — | ✅ `ClientQueueIntegrationTest` | ✅ pastas `07` e `error tests` |
| 4 | Sem serviço: recusado; sem token: 401 | — | ✅ `AttendanceIntegrationTest` | ✅ pasta `07` |
| 4b | O profissional põe na fila um cliente sem app: quem está com a fila aberta vê na hora, sem aviso nem push; quem entrou antes segue com o mesmo lugar e horário (DEC-597) | — | ✅ `WebSocketIntegrationTest` | — |

## Duplo ingresso (#38)

| # | Caso | U | I | N |
|---|---|---|---|---|
| 5 | Já na fila (SCHEDULED, IN_PROGRESS, PAUSED, LATE): 409 `CLIENT_ALREADY_IN_QUEUE` | — | ✅ `DoubleQueueEntryIntegrationTest` | ✅ pasta `07` |
| 6 | Outro cliente entra normalmente; depois de FINISHED ou CANCELLED, o mesmo entra de novo | — | ✅ `DoubleQueueEntryIntegrationTest` | — |
| 7 | Terminou sem pagar: a fila nova dá 409 `PAYMENT_PENDING` | — | ✅ `DoubleQueueEntryIntegrationTest` | ✅ pasta `08o` |
| 8 | Dois pedidos simultâneos: um 201 e um 409, nunca dois atendimentos | — | ✅ `DoubleQueueEntryIntegrationTest` | — |
| 9 | Na fila do dono, o mesmo cliente ainda entra na do funcionário (D1) | — | ✅ `DoubleQueueEntryIntegrationTest` | — |

## Abrir e fechar a fila (S1a)

| # | Caso | U | I | N |
|---|---|---|---|---|
| 10 | O profissional nasce com a fila fechada; abrir à mão aceita | — | ✅ `AcceptingNewDrainIntegrationTest` | ✅ pastas `07` e `S1a` |
| 11 | Fila fechada: walk-in e intenção para agora 409 `PROFESSIONAL_NOT_ACCEPTING_NEW`; intenção futura 201; quem já está recebe `QUEUE_CLOSING` | — | ✅ `AcceptingNewDrainIntegrationTest` | ✅ pasta `S1a` |
| 12 | Terminar o último com a fila fechada: sai (OFF) e a loja fecha; sem nada ativo, sai na hora | — | ✅ `AcceptingNewDrainIntegrationTest` | ✅ pasta `S1a` |
| 13 | Voltar de OFF para WORKING abre a loja, mas não reabre a fila | — | ✅ `AcceptingNewDrainIntegrationTest` | ✅ pasta `S1a` |
| 14 | Fechar a loja com fila ativa: 409 | — | ✅ `CloseEstablishmentGateIntegrationTest` | ✅ pasta `07` |

## Vez adiantada

| # | Caso | U | I | N |
|---|---|---|---|---|
| 15 | Na entrada, o horário prometido = entrada + espera | — | ✅ `EarlierTurnIntegrationTest` | — |
| 16 | A vez adiantou 30 min e ficou a menos de 1 h: avisa; menos de 5 min ou a 1 h ou mais: não avisa | ✅ `EarlierTurnServiceTest` | — | — |
| 17 | O atraso só conta da promessa; aceitar o horário novo o torna o prometido; pelo atendimento de outro: 403 | ✅ `EarlierTurnServiceTest` | ✅ `EarlierTurnIntegrationTest` | ✅ pasta `error tests` (401) |

## Atraso e falta

| # | Caso | U | I | N |
|---|---|---|---|---|
| 18 | Marcar atrasado: cai uma posição sem sair da fila; de novo, mais uma; desfazer volta a SCHEDULED | — | ✅ `LateAttendanceIntegrationTest` | ✅ pasta `08c` |
| 19 | Atender o atrasado direto; remover o atrasado: REMOVED | — | ✅ `LateAttendanceIntegrationTest` | ✅ pasta `08g` |
| 20 | Erros do atraso: em atendimento 400; desfazer sem estar atrasado 400; outra loja 403/404; cliente 403; sem token 401 | — | ✅ `LateAttendanceIntegrationTest` | ✅ pasta `08c` |
| 21 | Primeiro agendado do dia: 409 `LATE_TOO_EARLY` até o horário + 10 min | — | ✅ `FirstOfDayLateIntegrationTest` | — |
| 22 | Falta cedo demais: 409 `NO_SHOW_TOO_EARLY`; quem não é o 1º: 409 `NO_SHOW_NOT_FIRST`; cliente: 403 | — | ✅ `NoShowEscalationIntegrationTest` | ✅ pasta `08g` |
| 23 | DEC-86: passada a espera, a falta vira atraso, o próximo sobe, sem multa; na 3ª, multa e REMOVED | — | ✅ `NoShowEscalationIntegrationTest` | — |

## Sair da fila (multa de saída)

| # | Caso | U | I | N |
|---|---|---|---|---|
| 24 | Tolerância: espera até 30 min dá 5 min; acima, 10 min; no limite exato já custa | ✅ `ExitPenaltyRuleTest` | — | — |
| 25 | Valor pelo tempo que falta: até 30 min R$ 5; de 31 a 59 R$ 3; 1 h ou mais, sem multa | ✅ `ExitPenaltyRuleTest` | — | — |

## Troca de posição e oferta aberta

| # | Caso | U | I | N |
|---|---|---|---|---|
| 26 | Propor troca válida 201; de outro cliente 403; duplicada 409; com quem já foi atendido 422 | — | ✅ `QueueSwapIntegrationTest` | — |
| 27 | Aceitar troca as posições; recusar não muda nada; só o alvo responde (403); já respondida 409 `SWAP_UNAVAILABLE` | — | ✅ `QueueSwapIntegrationTest` | ✅ pasta `08n` (oferta) |
| 28 | Proponente atendido ou que cancela: a proposta vira CANCELLED | — | ✅ `QueueSwapIntegrationTest` | — |
| 29 | Oferta aberta (DEC-289/294): publicar, listar, aceitar, recusar, cancelar, expirar; de fora da fila | — | ✅ `SwapOffer*IntegrationTest` | ✅ pasta `08n` |
| 32 | Tempo real: ao aceitar a solicitação de hoje, a oferta ou a troca, a fila sai depois de gravar, já com a mudança; transação desfeita não avisa; o "próximo da fila" sai uma vez | ✅ `QueueWebSocketPublisherTest` | ✅ `QueueAfterCommitIntegrationTest` | — |

## Promoção da intenção

| # | Caso | U | I | N |
|---|---|---|---|---|
| 30 | INTENTION vira SCHEDULED e entra na fila; cancelada antes: nada; segunda vez: nada; a de menor horário primeiro | ✅ `IntentionPromotionSchedulerTest` | ✅ `IntentionPromotionIntegrationTest` | — |
| 31 | O profissional promove um cliente ao 1º lugar (S7): 200; cliente 403; sem token 401; inexistente 404 | — | ✅ `PromoteToFrontIntegrationTest` | ✅ pasta `08k` |

## Lacunas

- **Troca direta (`/queue-swaps`) no Newman:** os casos 26 e 28 só têm integração; o Newman cobre a oferta aberta (08n),
  que é o caminho que o app usa hoje. Fica como está.
- **O que depende do relógio** (casos 2, 15, 16, 21, 23 a 25 e 30) não cabe no Newman, que roda em segundos; a unidade e a
  integração usam relógio controlado.
- **Nenhum caso sem teste de máquina.**
