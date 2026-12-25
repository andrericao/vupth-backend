# Casos de teste — Painel (DEC-446)

Recurso: entrar no Painel, permissões e convites, números e consultas, dinheiro, campanhas, recursos por chave, caixa do suporte
e ferramentas de teste. A conta do dinheiro em si está em `pagamento-e-split.md`, `indicacao.md` e `cupom.md`.
Rotas: `/admin/**`, `/support/**`, `/payment-gateway`, `/settings/service-min-price`, `/professional/me/fee-notice`.
Regras: sessão e duração (DEC-187), 2º fator (DEC-177), dívida (DEC-343, 406, 408), semana fechada (DEC-404), corte e multa
separados (DEC-93), aviso do Asaas para investigar (DEC-422), dono do staging (DEC-468).

Colunas: **U** = unidade, **I** = integração (mvn), **N** = Newman (`postman/collection.json`, pasta indicada).
✅ coberto, ❌ falta, — não se aplica ou não tem nesse nível (o caso está coberto em outra coluna).
No Newman não há conta de ADMIN: ele só prova que as rotas recusam quem não é (403).

## Entrar e sair

| # | Caso | U | I | N |
|---|---|---|---|---|
| 1 | Cadastrar o 2º fator, confirmar e receber 8 códigos de recuperação; cada um vale uma vez | ✅ `AdminTotpServiceTest` | ✅ `AdminTotpIntegrationTest` | — |
| 2 | 5 códigos errados travam por 15 minutos (429 `ADMIN_TOTP_LOCKED`), até com o certo | ✅ `AdminTotpServiceTest` | ✅ `AdminTotpIntegrationTest` | — |
| 3 | Com o fator cadastrado, o token do login comum dá 401 `ADMIN_TOTP_REQUIRED`; na produção é obrigatório | ✅ `AdminTotpRequiredConfigTest` | ✅ `AdminTotpOptionalIntegrationTest` | — |
| 4 | Renovar sem senha nem código; refresh reusado depois da folga encerra a sessão | — | ✅ `AdminSessionIntegrationTest` | ✅ `27` (desconhecido 401) |
| 5 | Duração: 8 horas por padrão, só o dono muda; teto de 30 dias | — | ✅ `AdminSessionIntegrationTest` | ✅ `27` (403) |
| 6 | Sair, trocar a senha ou desativar a conta encerra a sessão | — | ✅ `AdminSessionIntegrationTest` | ✅ `27` (sair sem sessão 204) |
| 7 | Login do Painel por cookie: o token fica fora do corpo | — | ✅ `WebCookieAdminTotpIntegrationTest` | — |

## Permissões, convites e auditoria

| # | Caso | U | I | N |
|---|---|---|---|---|
| 8 | O dono abre tudo; o convidado, só a área dele (403 `ADMIN_PERMISSION_DENIED`); rota sem área é só do dono | ✅ `AdminAccessFilterTest` | ✅ `AdminAccessIntegrationTest` | — |
| 9 | Quem não é ADMIN recebe 403 | — | ✅ `AdminAccessIntegrationTest` e o teste de cada rota | ✅ `08l`, `25`, `26`, `27` |
| 10 | Todo pedido entra na auditoria, sem senha, código, CPF, Pix ou telefone | ✅ `AdminAccessFilterTest` | ✅ `AdminAccessIntegrationTest`, `AdminReadIntegrationTest` | — |
| 11 | Convite: o link vale uma vez; quem já tem conta ganha o papel; revogado não aceita | — | ✅ `AdminInvitationIntegrationTest` | — |
| 12 | Mudar permissões e tirar o acesso; o dono e a própria conta ficam protegidos | — | ✅ `AdminInvitationIntegrationTest` | — |

## Números e consultas

| # | Caso | U | I | N |
|---|---|---|---|---|
| 13 | Visão geral, séries, dinheiro de hoje e alertas, com a comparação | ✅ `AdminMetricsServiceTest` | ✅ `AdminMetricsIntegrationTest` | — |
| 14 | Indicadores por período: receita por hora, ocupação, espera, falta e retorno | ✅ `AdminIndicatorsServiceTest` | ❌ | ✅ `08l` (403) |
| 15 | Usuários e lojas: busca, páginas até 100, sem telefone nem senha | — | ✅ `AdminReadIntegrationTest` | — |
| 16 | Início sem código, por profissional | — | ❌ pela rota | ✅ `08l` (403) |
| 17 | Posição mais funda da loja aberta na vitrine | ✅ `ShowcaseMetricsTest` | ✅ `DeepestShowcasePositionIntegrationTest` | — |

## Dinheiro

| # | Caso | U | I | N |
|---|---|---|---|---|
| 18 | Saldo do app, contas e tarifas de Pix, totais | ✅ `AppBalanceServiceTest`, `FinanceAccountServiceTest` | ✅ `AppBalanceIntegrationTest`, `FinanceAccountsIntegrationTest` | ✅ `27` (403) |
| 19 | Corte e multa separados, por atendimento, dia e mês | ✅ `AdminCutPenaltyReportServiceTest` | ✅ `AdminCutPenaltyReportIntegrationTest` | ✅ `26` (403) |
| 20 | Conferência com o Asaas: sem a chave 503; período errado 400 e 422 | ✅ `AsaasCheckServiceTest` | ✅ `AppBalanceIntegrationTest` | ✅ `27` (403) |
| 21 | Dívida do profissional: lista, detalhe, quitar | — | ✅ `DebtIntegrationTest` | ✅ `26` (403) |
| 22 | Ligar a conexão do Asaas sem a chave 422 `ASAAS_NOT_CONFIGURED`; desligar sempre pode | — | ✅ `PaymentGatewayIntegrationTest` | ✅ `27` (403) |
| 23 | Preço mínimo: padrão R$ 5,00, o ADMIN muda; negativo 422 | — | ✅ `ServiceMinPriceIntegrationTest` | ✅ `27` |
| 24 | Tabela de taxas do Asaas e aviso único ao profissional | — | ✅ `AppFeatureIntegrationTest` | — |
| 25 | Avisos do Asaas para investigar: resolver uma vez, some das abertas | — | ✅ `InvestigationIntegrationTest` | ✅ `27` (403) |
| 26 | Estornar um pagamento, com motivo | ✅ `PaymentServiceTest` | ❌ pela rota (PR #238) | — |
| 27 | Multas: lista por tipo e busca; contestada, manter ou anular; paga avulsa, confirmar | — | ✅ `AdminFineIntegrationTest`, `PenaltyContestIntegrationTest`, `PenaltyPaymentIntegrationTest` | ✅ `07`, `26` (403) |
| 28 | Pagamentos que o cliente contestou | — | ❌ pela rota | — |
| 29 | Preço novo: prévia sem mudar nada, publicar, histórico | ✅ `PricePolicyServiceTest` | ✅ `PricePolicyIntegrationTest` | — |

## Campanhas e bonificação

| # | Caso | U | I | N |
|---|---|---|---|---|
| 30 | Criar, editar, pausar, retomar e encerrar; cupom repetido 409; campo errado 422 | ✅ `AdminCampaignServiceTest` | ✅ `AdminCampaignIntegrationTest` | ✅ `25` (403) |
| 31 | Funil da campanha; campanha que não existe 404 | — | ✅ `AdminCampaignFunnelIntegrationTest` | ✅ `26` (403) |
| 32 | Prêmios a pagar, marcar pago, créditos, liberar e desfazer | ✅ `AdminReferralServiceTest` | ✅ `ReferralCreditIntegrationTest` | ✅ `25`, `26` (403) |
| 33 | Só a semana fechada entra no pagamento | ✅ `AdminReferralServiceTest` | ✅ `ReferralCreditIntegrationTest` | — |
| 34 | Repasse automático: desligado 409, nada transferido | ✅ `AdminReferralServiceTest` | ❌ pela rota | — |

## Recursos por chave e suporte

| # | Caso | U | I | N |
|---|---|---|---|---|
| 35 | Chave desligada, por conta, por porcentagem e por dependência; histórico com o valor anterior; sem motivo 422 | — | ✅ `AppFeatureIntegrationTest` | ✅ `25` (403) |
| 36 | Formulário do suporte: grava e manda o e-mail; e-mail que falha não perde a mensagem; campo-isca não envia | ✅ `SupportContactServiceTest` | ✅ `SupportContactIntegrationTest` | ✅ `24` |
| 37 | Teto de envios por dia, por IP e geral | ✅ `SupportContactQuotaTest` | — | — |
| 38 | Caixa do suporte e votos dos artigos no Painel; o mesmo IP não soma | — | ✅ `AdminSupportMessageIntegrationTest`, `ArticleVoteIntegrationTest` | ✅ `24` (slug 422) |
| 39 | Mensagem sai em 12 meses e voto em 90 dias | ✅ `SupportRetentionSchedulerTest` | ✅ `SupportRetentionIntegrationTest` | — |

## Ferramentas de teste

| # | Caso | U | I | N |
|---|---|---|---|---|
| 40 | Token de teste: lista curta de rotas, revogar, vencer; no Asaas real ele some | ✅ `TestTokenPolicyTest` | ✅ `TestTokenIntegrationTest` | ✅ `27` (403) |
| 41 | Rodada de teste: uma loja em um teste só; finalizar tira todas | — | ✅ `TestRunIntegrationTest` | — |
| 42 | Conta de teste: o Saldo e o Extrato batem com o gabarito; Asaas conectado 409 | — | ✅ `TestAccountIntegrationTest` | ✅ `27` (403) |
| 43 | ADMIN do staging pelas variáveis; fora do staging nada acontece | ✅ `TestAdminSeederPermissionsTest` | ✅ `TestAdminSeederIntegrationTest` | — |

## Lacunas

- **Casos 14, 16 e 28:** nenhum teste abre a rota como ADMIN (`/admin/indicators`, `/admin/start-without-code` e
  `/admin/pagamentos-contestados`).
- **Caso 34:** o repasse automático só tem unidade.
- **Caso 37:** o teto do suporte só tem unidade.
- **Exemplos de resposta:** as rotas `/admin` não têm exemplo na coleção; o Painel precisa deles.
- Tudo isso cabe em `faltas-de-teste-da-varredura`.
