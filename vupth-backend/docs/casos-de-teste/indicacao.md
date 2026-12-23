# Casos de teste — indicação (DEC-446)

Recurso: toda conta tem um link; quem chega por ele e faz o primeiro corte rende uma bonificação a quem indicou, dentro
da campanha de link; o Painel libera e paga.
Rotas: `GET /referrals/me`, `GET /referrals/me/credits`, `GET /referrals/me/payments`, `POST /referrals/claim`,
`GET /admin/referrals/credits|payouts|pending-release`, `POST /admin/referrals/release`, `POST /admin/referrals/payments/{id}/reverse`,
`GET /admin/campaigns/balance`.
Regras: compartilhe-e-ganhe (DEC-113: todo papel tem link), DEC-123 (quem trouxe o cliente ganha), DEC-124 (vaga e uso
único), DEC-132 (repasse automático), DEC-303 (sem código, só depois da confirmação), DEC-404 (semana fechada),
prêmio de teste fora do a pagar, campanhas passadas paginadas.

Colunas: **U** = unidade, **I** = integração (mvn), **N** = Newman (`postman/collection.json`, pasta `26`;
`sandbox` = `asaas-sandbox.collection.json`, à mão). ✅ coberto, ❌ falta, — não se aplica (a campanha nasce no Painel; o
Newman não tem conta ADMIN).

## Link e chegada

| # | Caso | U | I | N |
|---|---|---|---|---|
| 1 | Sem código nasce um de 6 letras legíveis, com o link e quantos chegaram; com código, devolve o mesmo | ✅ `ReferralServiceTest` | ✅ `ReferralIntegrationTest` | ✅ `26` |
| 2 | Todo papel tem link, cliente também (DEC-113); sem login 401; código vazio 422 | ✅ `ReferralServiceTest` | ✅ `ReferralIntegrationTest` | ✅ `26` |
| 3 | Claim liga o cliente (sem diferenciar maiúscula, sem espaço); repetido inofensivo; outro 409; o próprio 422; inexistente 404 | ✅ `ReferralServiceTest` | ✅ `ReferralIntegrationTest` | ✅ `26` (200, 404) |
| 4 | O claim escolhe uma campanha: a do link se quem indicou entrou nela, senão a adesão mais antiga no ar; sem campanha, registra sem prêmio | ✅ `ReferralServiceTest` | — | ✅ sandbox (cc.3b) |
| 5 | DEC-124: link de campanha encerrada ou esgotada abre, mas o claim dá `CAMPAIGN_ENDED` ou `CAMPAIGN_SOLD_OUT`; uso único por cliente; corrida de dois claims | ✅ `ReferralServiceTest` | — | — |
| 6 | Minhas campanhas de link: no ar primeiro, encerradas paginadas; `size` acima de 100 dá 422 | ✅ `ReferralServiceTest` | — | ✅ `26` |

## Bonificação (crédito)

| # | Caso | U | I | N |
|---|---|---|---|---|
| 7 | Cliente pelo link do dono que atende: o Finalizar credita a ele (DEC-123); o segundo corte não | ✅ `ReferralCreditServiceTest` | ✅ `ReferralCreditIntegrationTest` | ✅ sandbox (bn.4) |
| 8 | Outro profissional atendeu: quem compartilhou leva o valor inteiro, travado até o André liberar | ✅ `ReferralCreditServiceTest` | ✅ `ReferralCreditIntegrationTest` | — |
| 9 | Link do dono, outro profissional atendeu: 60% ao profissional e 40% ao dono; parte zero, só a outra | ✅ `ReferralCreditServiceTest` | — | — |
| 10 | Quem conta: qualquer loja ou só a de quem indicou | ✅ `ReferralCreditServiceTest` | — | — |
| 11 | DEC-124: a vaga é tomada no início do corte; sem vaga não paga; recomeçar não consome outra; quem tem não perde | ✅ `ReferralCreditServiceTest` | — | — |
| 12 | Sem crédito: sem indicação, já dado, não é o 1º corte, sem campanha, fora dos dias, sem valor, não terminou; teto da campanha | ✅ `ReferralCreditServiceTest` | — | — |
| 13 | DEC-303: começou sem código, a bonificação só nasce quando o cliente confirma | — | ✅ `ReferralCreditIntegrationTest` | — |
| 14 | Prêmio de teste herda a marca do corte de teste e fica fora do a pagar | ✅ `ReferralCreditServiceTest` | ✅ `ReferralCreditIntegrationTest` | — |
| 15 | Uma falha no crédito só é registrada; não derruba o Finalizar | ✅ `ReferralCreditServiceTest` | — | — |
| 16 | O profissional vê a lista de prêmios; sem login 401 | — | ✅ `ReferralCreditIntegrationTest` | ✅ `26` |

## Painel e pagamento

| # | Caso | U | I | N |
|---|---|---|---|---|
| 17 | Lista por campanha, pessoa e chave Pix, com e sem os de teste; nome vazio cai no e-mail | ✅ `AdminReferralServiceTest` | ✅ `ReferralCreditIntegrationTest` | ✅ `26` (403 sem ADMIN) |
| 18 | Liberar o travado; marcar como pago devolve quantos; nada em aberto 404 `REFERRAL_NOTHING_TO_PAY` | ✅ `AdminReferralServiceTest` | ✅ `ReferralCreditIntegrationTest` | ✅ `26` (403) |
| 19 | Próximo pagamento: semanal no próximo dia, mensal neste mês ou no próximo; DEC-404: só a semana fechada | ✅ `AdminReferralServiceTest` | — | — |
| 20 | Repasse automático (DEC-132): desligado 409 e nada transferido; ligado, transfere pelo Pix do Asaas | ✅ `AdminReferralServiceTest` | — | — |
| 21 | Balanço por campanha: gerado, travado, a pagar, pago; fora do período zera | — | ✅ `ReferralCreditIntegrationTest` | — |

## Lacunas

- **Nenhum caso sem teste de máquina.**
- **Sem Newman:** o que pede uma campanha de link no ar (criada no Painel, com ADMIN) — casos 5, 8 a 15, 19 a 21. A
  coleção `sandbox` faz o caminho inteiro contra o Asaas de verdade, à mão.
