# Casos de teste — pagamento e split (DEC-446)

Recurso: o cliente paga o corte por Pix (direto ao profissional ou pela cobrança do Asaas, com a divisão para a carteira
dele); o profissional confirma; o que ele recebe por fora vira dívida com o app, abatida nos cortes seguintes; o saldo e o
extrato mostram tudo.
Rotas: `PUT|GET|DELETE /professional/me/pix`, `GET /attendances/{id}/payment`, `POST /attendances/{id}/payment/claim`
(“Já paguei”), `.../payment/confirm` (“Recebi”), `.../payment/refuse` (“Não recebi”), `.../payment/contest`, o finish com
`payment_received`, `POST /admin/attendances/{id}/refund` (estorno),
`GET /payment-gateway`, `PUT /admin/settings/asaas-connection`, `POST /professional/me/payment-account`, `POST /webhooks/asaas`,
`GET /professional/me/balance`, `GET /professional/me/reports`, `GET /admin/finance/app-balance`, `GET /admin/finance/asaas-check`,
`GET /admin/debts`.
Regras: pagamento-pix, DEC-65/129 (chave do dono), DEC-83 (SPLIT_PIX), DEC-91 (o app nunca perde), DEC-119 (webhook),
DEC-127, DEC-136, DEC-186 (chave de taxa), DEC-337, DEC-343 (abatimento), DEC-347, DEC-404, DEC-406 a 411, DEC-415.

Colunas: **U** = unidade, **I** = integração (mvn), **N** = Newman. Coleções: `collection.json` (pasta), `contas` =
`contas.collection.json` + `contas.json` (10 cenários com o Asaas falso, no testar.sh), `sandbox` =
`asaas-sandbox.collection.json` (o Asaas de verdade, à mão, com o token do ADMIN). ✅ coberto, ❌ falta, — não se aplica.

## Chave Pix do profissional

| # | Caso | U | I | N |
|---|---|---|---|---|
| 1 | Salva normalizada; tipo que não bate 422 `PIX_KEY_INVALID`; nome fora de 1..25 422; sem chave 404; DELETE 204 | ✅ `PaymentServiceTest` | ✅ `PaymentIntegrationTest` | ✅ `08o` |
| 2 | Sem chave dele: a do dono só se ele oferecer (DEC-65/129); com a dele, vale a dele | ✅ `PaymentServiceTest` | — | — |
| 3 | O copia-e-cola segue o padrão (CRC, campos, limites) | ✅ `PixBrCodeTest` | — | — |

## Pagamento do atendimento (Pix direto)

| # | Caso | U | I | N |
|---|---|---|---|---|
| 4 | Nasce PENDING já na fila; o cliente vê o valor (serviços + multas) e o copia-e-cola; quem não é parte 403 | ✅ `PaymentServiceTest` | ✅ `PaymentIntegrationTest` | ✅ `08o` |
| 5 | “Já paguei”: só o cliente, só de PENDING; de novo 409 `PAYMENT_INVALID_STATUS`; o ponto do profissional conta 1 | ✅ `PaymentServiceTest` | ✅ `PaymentIntegrationTest` | ✅ `08o` |
| 6 | “Não recebi”: só o profissional; volta a PENDING; de novo 409 | — | — | ✅ `08o` |
| 7 | “Recebi”: profissional ou dono; pago de novo 409; outro 403; o atendimento fica PAID | ✅ `PaymentServiceTest` | ✅ `PaymentIntegrationTest` | ✅ `08o` |
| 8 | O “Sim” do modal (finish com `payment_received`) termina pago | ✅ `PaymentServiceTest` | ✅ `PaymentIntegrationTest` | ✅ `08o` |
| 9 | Terminou sem o “Sim”: fica devendo; fila, agenda e pedido de corte dão 409 `PAYMENT_PENDING` | ✅ `PaymentServiceTest` | ✅ `PaymentIntegrationTest` | ✅ `08o` |
| 10 | F4: o “Recebi” fica declarado (quem, quando, aparelho); o cliente contesta ou confirma; contestar já pago 409 (DEC-304) | — | ✅ `PaymentIntegrationTest` | ✅ `08o` |
| 11 | DEC-83 (SPLIT_PIX): o cliente vê a multa e o total; o profissional e o dono veem só o serviço | ✅ `PaymentServiceTest` | — | — |
| 12 | Interruptor “Pix só confirma” do dono: nasce desligado; sem corpo 400; cliente 403; sem token 401 | ✅ `PaymentServiceTest` | ✅ `PaymentIntegrationTest` | — |

## Asaas: conexão e cobrança

| # | Caso | U | I | N |
|---|---|---|---|---|
| 13 | `GET /payment-gateway` é público e nasce desconectado; só o ADMIN liga; sem a chave 422 `ASAAS_NOT_CONFIGURED` | ✅ `PaymentGatewayServiceTest` | ✅ `PaymentGatewayIntegrationTest` | ✅ pasta `27`, sandbox |
| 14 | Conectado: a cobrança Pix nasce com o QR e a referência do atendimento; o cliente vê só o Pix dela (DEC-337) | ✅ `PaymentGatewayServiceTest`, `PaymentServiceTest` | — | ✅ contas, sandbox |
| 15 | Não cria cobrança: desconectado, já com cobrança, abaixo de R$ 5,00, sem cliente, no real sem CPF; o Asaas recusando não quebra | ✅ `PaymentGatewayServiceTest` | ✅ `PaymentGatewayIntegrationTest` | ✅ sandbox (E1) |
| 16 | Cobrança duplicada pela rota de teste: 409 `ASAAS_CHARGE_EXISTS` | ✅ `PaymentGatewayServiceTest` | — | ✅ sandbox (ca.8) |
| 17 | Webhook: token errado 403; grava o evento; reenvio ignorado; RECEIVED e CONFIRMED quitam (forma PIX) | ✅ `AsaasWebhookAndClientTest`, `PaymentGatewayServiceTest` | ✅ `AsaasSandboxIntegrationTest` (token e reenvio) | ✅ contas, sandbox (V2) |
| 18 | O “Recebi” manual cancela a cobrança aberta | ✅ `PaymentGatewayServiceTest` | — | ✅ contas |
| 19 | Erros do Asaas viram `ASAAS_BAD_RESPONSE`, `ASAAS_REJECTED`, `ASAAS_UNREACHABLE` (502); sem chave 503 | ✅ `AsaasWebhookAndClientTest` | — | — |
| 20 | Nenhum e-mail do cliente vai ao log | ✅ `AsaasWebhookAndClientTest` | — | — |

## Divisão (split) e conta de recebimento

| # | Caso | U | I | N |
|---|---|---|---|---|
| 21 | Conta de recebimento: cliente 403; sem login 401; sem aceite 422; sem conta 404; sem a chave 503 | ✅ `PaymentAccountServiceTest` | ✅ `PaymentAccountIntegrationTest` | ✅ pasta `27` (403), sandbox (ow.6b) |
| 22 | Com a conta no mesmo modo, o estipulado vai à carteira dele e o resto fica no app | ✅ `PaymentGatewayServiceTest` | — | ✅ contas, sandbox |
| 23 | Sem divisão: sem conta, com cupom, sem o valor dele ou com ele ≥ cobrado | ✅ `PaymentGatewayServiceTest` | — | — |
| 24 | Encaixe (DEC-136): o adicional vai na mesma cobrança; ele leva o estipulado mais metade do adicional | ✅ `PaymentGatewayServiceTest` | — | — |
| 25 | DEC-415: o Asaas cancelou o split; o corte fica e sai o que tinha entrado, uma vez | ✅ `ProfessionalBalanceServiceTest` | — | — |

## Preço e taxa (o app nunca perde, DEC-91)

| # | Caso | U | I | N |
|---|---|---|---|---|
| 26 | Divisão do preço: partes com 2 casas; preço termina em ,90; prova real; recusa zero, negativo, mais de 2 casas | ✅ `PriceSplitTest` | — | — |
| 27 | Todo preço de R$ 1,00 a R$ 1.000,00: a taxa cobre Pix, débito e crédito à vista | ✅ `PaymentSweepTest` | — | — |
| 28 | Serviço já gravado mantém a divisão antiga (4%); abaixo de R$ 30 com e sem absorver os 6% | ✅ `PriceSplitTest`, `PaymentSweepTest` | — | — |
| 29 | Multa junto do corte nunca rende menos que separada | ✅ `PaymentSweepTest` | — | — |

## Dívida e abatimento

| # | Caso | U | I | N |
|---|---|---|---|---|
| 30 | Chave de taxa desligada: sem dívida; ligada, o “Recebi” por fora grava a dívida (preço − o que recebe) | ✅ `ProfessionalDebtServiceTest` | ✅ `DebtIntegrationTest` | ✅ contas |
| 31 | Toda forma por fora gera dívida (Pix direto, cartão, nota, sem dizer); pelo gateway não | ✅ `ProfessionalDebtServiceTest` | — | ✅ contas |
| 32 | Com cupom, a dívida é só o que passa da parte dele; pagou o cheio, desfaz o repasse (DEC-127) | ✅ `ProfessionalDebtServiceTest` | — | ✅ contas |
| 33 | Abatimento (DEC-343): até R$ 5 por corte pelo Asaas; reservado não conta; estornado, a dívida volta | ✅ `ProfessionalDebtServiceTest` | ✅ `DebtIntegrationTest` | ✅ contas |
| 34 | DEC-406: por fora com multa deve 7,90; os próximos dois pelo app abatem 5,00 e 2,90; zera | — | ✅ `DebtIntegrationTest` | ✅ contas |
| 35 | Cobrança aberta paga em dinheiro: é por fora; a reserva não vale | — | ✅ `DebtIntegrationTest` | ✅ contas |
| 36 | A partir de R$ 25 avisa e traz o Pix de cobrança; a simulada nunca conta | ✅ `ProfessionalDebtServiceTest` | — | ✅ contas (limite de 25) |
| 37 | O Painel lista e quita; o detalhe mostra serviço, cliente, data, forma, parte e taxa (DEC-347) | ✅ `ProfessionalDebtServiceTest`, `DebtDetailServiceTest` | ✅ `DebtIntegrationTest` | — |

## Saldo, extrato e relatório

| # | Caso | U | I | N |
|---|---|---|---|---|
| 38 | Extrato: pelo Asaas a parte dele, por fora o cheio, o abatimento, o acerto, a bonificação | ✅ `ProfessionalBalanceServiceTest` | — | ✅ contas |
| 39 | Saldo do período e os pendentes (prêmio travado, cupom a pagar, dívida); pago na quarta seguinte (DEC-404) | ✅ `ProfessionalBalanceServiceTest` | — | ✅ contas |
| 40 | DEC-409 a 411: com multa, com dívida, sem gateway, valor digitado | ✅ `ProfessionalBalanceServiceTest` | — | ✅ contas |
| 41 | Relatório do profissional: recebido, taxas, dívida pendente e cortes | ✅ `ReportNetRevenueTest` | — | ✅ pasta `27` |
| 42 | Saldo do app e conferência do Asaas: só o ADMIN; sem a chave 503; período errado 400/422 | ✅ `AppBalanceServiceTest` | ✅ `AppBalanceIntegrationTest` | ✅ pasta `27` (403), sandbox (V3) |

## Estorno

| # | Caso | U | I | N |
|---|---|---|---|---|
| 43 | Estorno total de cobrança paga grava o motivo e devolve a multa a pendente; aberta, já estornada ou sem Asaas 409 | ✅ `PaymentServiceTest` | — | — |
| 44 | Pix do Asaas pago depois do “Recebi” manual e estornado; aviso repetido de cobrança paga não estorna | ✅ `PaymentServiceTest` | — | — |

## Lacunas

- **Nenhum caso sem teste de máquina.**
- **Sem Newman (só unidade):** casos 2, 3, 11, 19, 20, 23 a 29, 43 e 44. São regras de cálculo ou respostas do Asaas que
  o Asaas falso do testar.sh não produz (estorno, split cancelado, erros de rede). A unidade é o lugar delas.
- **O Asaas de verdade** só roda à mão (coleção `sandbox`, com o token do ADMIN). Os testes do sandbox esperam a conta
  jurídica de teste do André (DEC-417).
