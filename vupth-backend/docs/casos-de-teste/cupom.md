# Casos de teste — cupom (DEC-446)

Recurso: o cliente ativa o cupom de uma campanha e o usa num corte; o desconto sai do que ele paga e o app repassa ao
profissional a diferença.
Rotas: `POST /campaigns/redeem` (ativar o código), `POST /attendances/intentions` e `POST /attendances/cut-requests`
(levar o cupom), `PATCH /attendances/cut-requests/{id}/accept`, o fim do atendimento, `GET /professional/me/credits`,
`GET /admin/campaigns`, `GET /admin/campaigns/balance`.
Regras: DEC-127 (com divisão, o app repassa a diferença), DEC-131 (desconto-no-link), DEC-136 (encaixe), DEC-186 (chave
de taxa), DEC-303 (sem código, só depois da confirmação), DEC-412 (cupom com multa), cupom-no-pedido-de-corte,
cupom-ativado-em-configuracoes.

Colunas: **U** = unidade, **I** = integração (mvn), **N** = Newman (`postman/collection.json`). ✅ coberto, ❌ falta,
— não se aplica. O Newman não tem conta ADMIN (a campanha nasce no Painel), então o caminho feliz fica na integração.

## Ativar e validar

| # | Caso | U | I | N |
|---|---|---|---|---|
| 1 | Código inexistente: 404 `CAMPAIGN_NOT_FOUND` | ✅ `CouponServiceTest` | ✅ `CouponIntegrationTest` | ✅ pasta `25` |
| 2 | Fora da lista de ativos (não ativado, desligado, já usado, outro tipo, outro público, dia errado, valor zero): 422 `COUPON_NOT_ACTIVE`, nada criado | ✅ `CouponServiceTest` | ✅ `CouponIntegrationTest` | — |
| 3 | Vencido: 422 `CAMPAIGN_ENDED` | ✅ `CouponServiceTest` | ✅ `CouponIntegrationTest` | — |
| 4 | Usado duas vezes no mesmo corte: 422 | — | ✅ `CouponIntegrationTest` | — |
| 5 | Convidado (sem conta) ignora o cupom | ✅ `CouponServiceTest` | — | — |
| 6 | Desconto no link (DEC-131): o claim só liga ao indicador; o redeem do código da campanha ativa e o 1º corte sai com desconto | — | ✅ `CouponIntegrationTest` | — |
| 7 | Créditos do profissional só para profissional: cliente recebe 403 | — | — | ✅ pasta `26` |

## Valor do desconto

| # | Caso | U | I | N |
|---|---|---|---|---|
| 8 | Valor fixo abate o valor; nunca passa do corte | ✅ `CouponServiceTest` | ✅ `CouponIntegrationTest` | — |
| 9 | Porcentagem sobre a base da campanha, arredondada em centavos | ✅ `CouponServiceTest` | ✅ `CouponIntegrationTest` | — |
| 10 | Base sem taxa usa o que o profissional recebe | ✅ `CouponServiceTest` | — | — |
| 11 | Sem cupom, nada muda | ✅ `CouponServiceTest` | — | — |

## Pedido de corte com cupom

| # | Caso | U | I | N |
|---|---|---|---|---|
| 12 | O pedido confere o cupom ao ser feito (422 se não vale) e o guarda | ✅ `CutRequestValidityTest` | ✅ `CouponIntegrationTest` | — |
| 13 | O aceite aplica o desconto ao corte | ✅ `CutRequestValidityTest` | ✅ `CouponIntegrationTest` | — |
| 14 | Cupom que deixou de valer até o aceite: aceita assim mesmo e avisa o cliente | ✅ `CutRequestValidityTest` | — | — |

## Crédito do profissional (o app repassa)

| # | Caso | U | I | N |
|---|---|---|---|---|
| 15 | Concluído com cupom: o desconto vira crédito do profissional, uma vez; ele consulta, o Painel soma, pago zera | ✅ `CouponCreditServiceTest` | ✅ `CouponIntegrationTest` | — |
| 16 | Não credita: sem concluir, sem cupom, sem desconto, de teste, já creditado, atendimento inexistente | ✅ `CouponCreditServiceTest` | — | — |
| 17 | O evento de fim de atendimento credita; uma falha só é registrada | ✅ `CouponCreditServiceTest` | — | — |
| 18 | DEC-186: chave de taxa desligada, o app cobre o desconto inteiro; ligada, a diferença do declarado | ✅ `CouponCreditServiceTest` | — | — |
| 19 | DEC-127: com divisão, o app repassa a diferença (R$ 30,00 − R$ 22,90 = R$ 7,10) | ✅ `CouponCreditServiceTest` | — | — |
| 20 | DEC-136: o adicional do encaixe não mexe no repasse | ✅ `CouponCreditServiceTest` | — | — |
| 21 | Pelo Asaas: o split já sai sem a tarifa e o app repassa o resto (R$ 4,09) | ✅ `CouponCreditServiceTest` | — | — |
| 22 | DEC-412: cobrança depois do fim; no pagamento o crédito vira 30,00 menos o split (com multa, 4,09) | ✅ `CouponCreditServiceTest` | — | — |
| 23 | Pago em dinheiro com a cobrança aberta: vale por fora (7,10) | ✅ `CouponCreditServiceTest` | — | — |
| 24 | Não mexe: crédito já pago, valor igual, corte não terminado, de teste, sem cupom | ✅ `CouponCreditServiceTest` | — | — |
| 25 | DEC-303: começou sem código, só credita depois da confirmação do cliente; contestado, nunca | ✅ `CouponCreditServiceTest` | — | — |

## Painel

| # | Caso | U | I | N |
|---|---|---|---|---|
| 26 | Balanço por campanha: gerado, travado, a pagar, pago; sem os de teste; por período | — | ✅ `ReferralCreditIntegrationTest` | ✅ pasta `25` (403 sem ADMIN) |

## Lacunas

- **Newman do caminho feliz:** fica de fora enquanto o Newman não tiver conta ADMIN para criar a campanha. A integração
  cobre de ponta a ponta (casos 1 a 4, 6, 8, 9, 12, 13 e 15).
- **Nenhum caso sem teste de máquina.** Os que só têm unidade (5, 10, 11, 14, 16 a 25) são regras de cálculo ou
  de evento, e a unidade é o lugar delas.
