# Casos de teste — vaga e encaixe (DEC-446)

Recurso: quando a fila cai de repente, o tempo livre vira uma vaga oferecida a quem cabe atrás e a quem monitora; o
profissional encaixa um cliente depois de N; o cliente pede encaixe pagando um adicional (chave `encaixe`); o cliente
pede para ser avisado quando a loja abrir ou a fila andar.
Rotas: `GET /vacancies/me`, `GET /vacancies/{id}`, `POST /vacancies/{id}/accept`, `POST|GET|DELETE /vacancy-watches`,
`POST /vacancy-watches/group`, `PATCH /attendances/{id}/fit-in?aheadCount=N`, `PATCH /attendances/{id}/undo-fit`,
`/fit-in-requests` (pedir, contrapor, aceitar, recusar, cancelar), `POST|GET|DELETE /open-watches`.
Regras: vaga por queda brusca, DEC-191 (2+ serviços: ALL ou ANY), encaixe (#38, rampa de ETA), DEC-136 (adicional 50/50),
DEC-141 (sigilo), DEC-190 (chave `encaixe`), BAK-14 (apoio ao profissional), avisar-quando-abrir (BAK-8, DEC-160).

Colunas: **U** = unidade, **I** = integração (mvn), **N** = Newman (`postman/collection.json`). ✅ coberto, ❌ falta,
— não se aplica (a queda brusca e o expediente pedem a fila andando ou o relógio; a chave `encaixe` nasce desligada).

## Vaga

| # | Caso | U | I | N |
|---|---|---|---|---|
| 1 | A queda brusca abre a vaga do tempo livre e a oferece a quem cabe atrás e a quem monitora; quem não recebeu leva 404 | — | ✅ `VacancyIntegrationTest` | — |
| 2 | Muitos aceites no mesmo instante: só um vence; os outros 409 `VACANCY_FILLED`; o repetido de quem venceu não duplica | — | ✅ `VacancyIntegrationTest` | — |
| 3 | Preenchida em parte: o que sobra vira vaga nova, oferecida a quem monitora | — | ✅ `VacancyIntegrationTest` | — |
| 4 | O “ok” de quem subiu fica com a vaga: ela sai da lista dos outros | — | ✅ `VacancyIntegrationTest` | — |
| 5 | Mesmo cliente em duas ofertas no mesmo horário: leva a 1ª; a 2ª dá 409 `VACANCY_TIME_CONFLICT` | — | ✅ `VacancyTwoOffersIntegrationTest` | — |
| 6 | Monitorar: criar 201, repetir não duplica (o mesmo id), listar, cancelar 204 | — | ✅ `VacancyIntegrationTest` | ✅ `29b` |
| 7 | Monitorar sem login: 401/403 (os papéis se somam: o profissional também é cliente e pode monitorar) | — | — | ✅ `29b` |
| 8 | 2+ serviços (DEC-191): ANY, aceitar um cancela os outros; ALL, mantém; sem dizer o modo 422 `VACANCY_INVALID` | — | ✅ `VacancyIntegrationTest` | ✅ `29b` (422) |
| 24 | Desistência (DEC-591): alguém sai da fila, a vaga abre, o aviso “Abriu uma vaga” chega, um leva e quem subiu recebe “Vaga preenchida” | — | ✅ `VacancyIntegrationTest` | — |
| 25 | Quem subiu também sai, ou o horário passa sem aceite: a vaga fecha, aceitar dá 409 `VACANCY_FILLED` e a próxima desistência abre outra | — | ✅ `VacancyIntegrationTest` | — |
| 26 | O serviço não cabe: 422 `VACANCY_DOES_NOT_FIT`; aviso de vaga com a validade vencida não recebe | — | ✅ `VacancyIntegrationTest` | — |
| 27 | Serviços de mesma duração e o profissional parado há alguns minutos: a folga fica menor que o serviço e a vaga não abre (regra em pergunta ao André) | — | ✅ `VacancyIntegrationTest` | — |

## Encaixe pelo profissional

| # | Caso | U | I | N |
|---|---|---|---|---|
| 9 | Encaixar depois de N: vai ao índice N e vira encaixe; N = 0 vai à frente; N além do tamanho vai ao fim | — | ✅ `FitInAttendanceIntegrationTest` | ✅ `08d` |
| 10 | Rampa: o encaixe entra com 0 e sobe uma fatia a cada cliente que sai da frente; quem está atrás não vê salto | — | ✅ `FitInAttendanceIntegrationTest` | — |
| 11 | Desfazer o encaixe volta ao tempo cheio; desfazer o que não é encaixe 400 | — | ✅ `FitInAttendanceIntegrationTest` | ✅ `08d` |
| 12 | Erros: em atendimento 400; N negativo 400; outra loja 403/404; cliente 403; sem token 401 | — | ✅ `FitInAttendanceIntegrationTest` | ✅ `08d` (400, 401) |

## Pedido de encaixe pelo cliente (chave `encaixe`)

| # | Caso | U | I | N |
|---|---|---|---|---|
| 13 | Chave desligada (padrão, DEC-190): pedir, listar e aceitar dão 404 `FIT_IN_DISABLED`, sem gravar | ✅ `FitInRequestServiceTest` | ✅ `FitInFeatureKeyIntegrationTest` | — |
| 14 | Pedir: nasce PENDING e avisa o profissional; só hoje, num horário que não passou; adicional não negativo; só serviço dele; um aberto por vez | ✅ `FitInRequestServiceTest` | ✅ `FitInRequestIntegrationTest` | — |
| 15 | Negociar: contrapor e contrapor de volta, cada um na sua vez | ✅ `FitInRequestServiceTest` | ✅ `FitInRequestIntegrationTest` | — |
| 16 | Aceitar cria o atendimento encaixado; o adicional se divide 50/50 (R$ 15,01: 7,50 e 7,51) (DEC-136) | ✅ `FitInRequestServiceTest` | ✅ `FitInFeatureKeyIntegrationTest` | — |
| 17 | Recusar (profissional) e cancelar (cliente) fecham e avisam; o horário passou, o pedido vence | ✅ `FitInRequestServiceTest` | ✅ `FitInRequestIntegrationTest` | — |
| 18 | Sigilo (DEC-141): outro usuário recebe o mesmo 404 do inexistente | ✅ `FitInRequestServiceTest` | ✅ `FitInRequestIntegrationTest` | — |
| 19 | Apoio (BAK-14): fatia por cliente, o mais afetado, se passa do fechamento | ✅ `FitInRequestServiceTest` | ✅ `FitInRequestIntegrationTest` | — |

## Avisar quando abrir

| # | Caso | U | I | N |
|---|---|---|---|---|
| 20 | Pedir 201, repetir 200 com o mesmo id, listar os de hoje, cancelar 204; o aviso sai uma vez quando ele entra em expediente | ✅ `OpenWatchServiceTest` | ✅ `OpenWatchIntegrationTest` | ✅ `29` |
| 21 | Erros: sem login 401; loja inexistente 404; profissional de outra loja 422; sem kind 422; cancelar o de outro 404 | ✅ `OpenWatchServiceTest` | ✅ `OpenWatchIntegrationTest` | ✅ `29` |
| 22 | Pedido da loja cobre o primeiro que entrar; a fila andou avisa quem pediu `QUEUE_MOVING` | ✅ `OpenWatchServiceTest` | ✅ `OpenWatchIntegrationTest` | — |
| 23 | Teto de 20 pedidos por dia: o 21º dá 429 `OPEN_WATCH_LIMIT` | ✅ `OpenWatchServiceTest` | — | — |

## Lacunas

- **Fechada neste PR:** o Newman não tinha nenhum passo de vaga. Entrou a pasta `29b` (casos 6 a 8): monitorar,
  repetir sem duplicar, listar, 2 serviços sem modo, cancelar, e o sem login.
- **Sem Newman:** a vaga em si (casos 1 a 5) pede a queda brusca da fila; o pedido de encaixe (13 a 19) pede a chave
  ligada, que nasce desligada. A integração cobre os dois.
- **Nenhum caso sem teste de máquina.**
