# Casos de teste — loja e profissional (DEC-446)

Recurso: criar a loja e o perfil de profissional, vitrine, endereço, horários, abrir e fechar, equipe e convites, serviços,
pausas, troca de dono, avisar quando abrir, relatórios e apagar a loja. O dia a dia da fila, a agenda e o dinheiro têm os seus
próprios documentos.
Rotas: `/establishment/**`, `/establishments/{id}/addresses`, `/geocoding/reverse`, `/professional/**`,
`/professional-queue/{id}/service-items`, `/api/v1/professionals/{id}/intervals`, `/affiliations/**`, `/email-invitations/**`,
`/ownership-transfers/**`, `/open-watches`, `/service-types`.
Regras: horário por dia e aberto ou fechado independentes (DEC-456), nenhuma loja dorme aberta (DEC-474), nasce Fora (DEC-344),
pausa conta do toque em Iniciar (DEC-390), aviso de preço (DEC-413 a 415), Instagram (DEC-405).

Colunas: **U** = unidade, **I** = integração (mvn), **N** = Newman (`postman/collection.json`, pasta indicada).
✅ coberto, ❌ falta, — não se aplica ou não tem nesse nível (o caso está coberto em outra coluna).

## Criar a loja e o perfil

| # | Caso | U | I | N |
|---|---|---|---|---|
| 1 | Criar a loja: 201, quem cria vira dono e continua cliente; nome em branco 422; sem token 401 | ✅ `QuickCreateEstablishmentUseCaseTest` | ✅ `EstablishmentIntegrationTest` | ✅ `02` |
| 2 | Até 5 lojas por dono; a sexta dá 409 `OWNER_STORE_LIMIT` | ✅ `QuickCreateUseCasesTest` | ✅ `OwnerStoreLimitIntegrationTest` | — |
| 3 | O dono vira profissional da própria loja; já é profissional 409 | ✅ `QuickCreateProfessionalUseCaseTest` | ✅ `ProfessionalIntegrationTest` | ✅ `02` |
| 4 | Criar o perfil sem loja: 201; repetido 409; nome em branco 422 | ✅ `RegisterProfessionalUseCaseTest` | ✅ `ProfessionalPartnerFlowIntegrationTest` | ✅ `03b` |
| 5 | Profissional de outra loja abre a própria e passa a atender nela, com o mesmo token | — | ✅ `ProfessionalOpensOwnEstablishmentIntegrationTest` | — |
| 6 | O profissional nasce Fora, com almoço e janta previstos e modo fila | — | ✅ `ProfessionalStatusIntegrationTest`, `ProfessionalMealSeedIntegrationTest`, `OperationModeIntegrationTest` | — |

## Dados da loja e do profissional

| # | Caso | U | I | N |
|---|---|---|---|---|
| 7 | Mudar os dados da loja, um ou vários campos; corpo vazio não muda nada; tipo inválido 400; dono errado 404 | — | ✅ `EstablishmentIntegrationTest` | ✅ `02c` |
| 8 | Foto da loja: o dono põe, troca e tira | — | ✅ `ProfilePhotoIntegrationTest` | ✅ `error tests` (401) |
| 9 | Mudar nome, especialidade, contato e Instagram; campo omitido não apaga, em branco limpa | — | ✅ `ProfessionalPartnerFlowIntegrationTest`, `ProfessionalContactPhoneIntegrationTest` | ✅ `03` (nome e especialidade) |
| 10 | Apelido aparece na loja e na busca, e acha com ou sem acento | — | ✅ `ProfessionalNicknameProjectionIntegrationTest` | — |
| 11 | Esconder a posição na fila: o cliente lê `false` e o tempo estimado continua | — | ✅ `ProfessionalContactPhoneIntegrationTest` | — |
| 12 | CPF: dígitos errados 422 `CPF_INVALID`; guardado cifrado, volta mascarado | — | ✅ `ProfessionalCpfIntegrationTest` | — |
| 13 | Busca do dono: só quem pode ser convidado; só o dono busca | — | ✅ `ProfessionalPartnerFlowIntegrationTest` | ✅ `03` |

## Endereço

| # | Caso | U | I | N |
|---|---|---|---|---|
| 14 | Cadastrar: 201; rua ou cidade em branco e CEP inválido 422 | — | ✅ `EstablishmentAddressIntegrationTest` | ✅ `05`, `17` |
| 15 | Coordenada (0,0), fora do globo ou pela metade 422 | ✅ `AddressCoordinatesTest` | ✅ `AddressCorrectionIntegrationTest` | ✅ `17` |
| 16 | Corrigir só o número não move o ponto; coordenada nova troca a antiga; `""` limpa o complemento | — | ✅ `AddressCorrectionIntegrationTest` | ✅ `17` |
| 17 | O serviço de mapas falhou ou não achou: o cadastro segue, sem coordenada | ✅ `AddressGeocodingServiceTest` | ✅ `AddressGeocodingIntegrationTest` | — |
| 18 | Endereço pela localização do aparelho: 200, não achou 404, sem login 401 | ✅ `GeocodingContractTest` | ✅ `AddressCorrectionIntegrationTest` | ✅ `17` |

## Vitrine

| # | Caso | U | I | N |
|---|---|---|---|---|
| 19 | Aberta e fechada aparecem, aberta antes; anônimo também vê; loja sem dono não quebra a lista | — | ✅ `OpenStatusListingFilterIntegrationTest` | ✅ `02d`, `19` |
| 20 | Filtros por nome, tipo, bairro, aberta agora, vaga e espera máxima, e combinados | — | ✅ `EstablishmentIntegrationTest`, `OpenStatusListingFilterIntegrationTest` | ✅ `02b`, `02d`, `05` |
| 21 | Por distância e raio; sem GPS a lista continua; loja sem coordenada vai para o fim | ✅ `HaversineTest` | ✅ `EstablishmentGeoSearchIntegrationTest` | ✅ `18` |
| 22 | Por cidade e UF, sem acento e sem caixa; o nome ganha do escopo; UF inválida 422 | ✅ `LocationFilterTest` | ✅ `EstablishmentLocationFilterIntegrationTest` | ✅ `18b` |
| 23 | Páginas: envelope com o total; sem `page` nem `size`, a lista inteira; `size` acima de 100 dá 422 | ✅ `ShowcasePageTest` | ✅ `EstablishmentPaginationIntegrationTest` | ✅ `02d` |
| 24 | Espera da loja: a menor entre os profissionais; uma loja com defeito não derruba as outras | ✅ `GetEstablishmentsQueueSummaryUseCaseTest` | ✅ `LegacyServiceItemTypeResilienceIntegrationTest` | — |
| 25 | O custo da lista não cresce com o número de lojas; teto da lista medido | ✅ `ShowcaseMetricsTest` | ✅ `EstablishmentListingCurveIntegrationTest` | — |
| 26 | Nota da loja ponderada pelos votos; próxima abertura | ✅ `RatingTotalsTest`, `EstablishmentNextOpeningTest` | — | — |

## Horários

| # | Caso | U | I | N |
|---|---|---|---|---|
| 27 | Semana da loja com os 7 dias; faltando dia ou com horário e fechado juntos 422 | ✅ `BusinessHoursTest` | ✅ `BusinessHoursIntegrationTest` | ✅ `02c` |
| 28 | Exceção por data: ganha da semana só naquele dia; data passada 422; apagar devolve a semana | ✅ `BusinessHoursTest` | ✅ `BusinessHoursIntegrationTest` | ✅ `02c`, `08m` |
| 29 | Virada da meia-noite e 24 horas | ✅ `BusinessHoursTest`, `ClosingTimeMathTest` | — | — |
| 30 | Semana do profissional dentro da loja; fora dela 422 `PROFESSIONAL_HOURS_OUTSIDE_ESTABLISHMENT` | ✅ `ProfessionalHoursIntersectionTest` | ✅ `ProfessionalHoursIntegrationTest` | ✅ `20` |
| 31 | Folga numa data e abrir dias soltos, com repetição da semana padrão | — | ✅ `ProfessionalHoursIntegrationTest` | — |
| 32 | Lembrete da agenda: pedidos perto de vencer e o domingo às 10h para quem não abriu a semana | ✅ `AgendaEveReminderSchedulerTest` | ✅ `AgendaReleasedAndRequestIntegrationTest` | ✅ `08l` (leitura) |

## Abrir e fechar

| # | Caso | U | I | N |
|---|---|---|---|---|
| 33 | Só abre com profissional que tem serviço (422) e com alguém trabalhando (409 `ESTABLISHMENT_NOBODY_WORKING`) | — | ✅ `EstablishmentIntegrationTest`, `OpenStoreNeedsSomeoneWorkingIntegrationTest` | ✅ `02b`, `04` (serviço) |
| 34 | O primeiro que trabalha abre a loja, intervalo mantém, o último que sai fecha | ✅ `EstablishmentOpenStatusServiceImplTest` | ✅ `OpenStatusDerivationIntegrationTest` | ✅ `S1a` |
| 35 | Quem abre é o profissional, não o relógio: aberta fora do horário publicado | ✅ `EstablishmentIsOpenNowTest` | ✅ `IsOpenEffectiveIntegrationTest`, `StoreProfessionalCoherenceIntegrationTest` | — |
| 36 | Fechar com cliente na fila 409; fechar leva todos a Fora e fecha as filas | — | ✅ `CloseEstablishmentGateIntegrationTest`, `StoreOperationalResetIntegrationTest` | ✅ `07`, `S1a` |
| 37 | O profissional da loja abre e fecha; o de outra loja 403 | — | ✅ `OpenStatusAccessIntegrationTest` | ✅ `S1` |
| 38 | Trabalhando sem serviço 422; Fora com fila própria 409 | — | ✅ `ProfessionalStatusIntegrationTest` | ✅ `S1a` (sem serviço) |
| 39 | Fechar a fila: ninguém novo entra, quem está é atendido, e o último que termina leva a Fora | ✅ `ProfessionalServiceImplCoverageTest` | ✅ `AcceptingNewDrainIntegrationTest` | ✅ `S1a` |
| 40 | Fim do expediente: avisa, espera e fecha; também só agenda, fila fechada e servidor que parou | ✅ `EstablishmentAutoCloseSchedulerTest`, `ClosingTimeMathTest` | ✅ `AutoCloseAtNightIntegrationTest`, `StoreNeverSleepsOpenIntegrationTest` | — |
| 41 | A primeira chegada do dia vira a hora de abertura; a segunda não muda | — | ✅ `RealOpeningTimeIntegrationTest` | ✅ `S1a` |
| 42 | Modo fila ou só agenda: com alguém na fila hoje, trava 409 `OPERATION_MODE_LOCKED` | — | ✅ `OperationModeIntegrationTest` | ✅ `error tests` (401) |
| 43 | Avisar quando abrir: sai uma vez; repetir não duplica; até 20 por dia (429) | ✅ `OpenWatchServiceTest` | ✅ `OpenWatchIntegrationTest` | ✅ `29` |

## Equipe

| # | Caso | U | I | N |
|---|---|---|---|---|
| 44 | O dono põe um profissional: 201; já vinculado 409; não existe 404; outro dono 403 | ✅ `AddProfessionalToEstablishmentUseCaseTest` | ✅ `ProfessionalPartnerFlowIntegrationTest` | ✅ `03c` |
| 45 | Pedir para entrar e convidar; só o outro lado aceita ou recusa; só quem fez cancela | ✅ `RequestAffiliationUseCaseTest`, `InviteProfessionalUseCaseTest`, `ResolveAffiliationUseCaseTest` | ✅ `AffiliationIntegrationTest` | ✅ `03e` |
| 46 | Um pedido pendente por vez; já respondido não muda | ✅ `RequestAffiliationUseCaseTest`, `ResolveAffiliationUseCaseTest` | ✅ `AffiliationIntegrationTest` | ✅ `03e` |
| 47 | Convite por e-mail sem conta vira convite comum quando a pessoa cria o perfil | — | ✅ `EmailInvitationIntegrationTest` | ✅ `03f` |
| 48 | Push e e-mail de cada passo; a falha do envio não desfaz o vínculo | ✅ `AffiliationNotifierTest` | — | — |
| 49 | Sair da loja ou ser tirado: 204; com cliente ativo 409 | ✅ `LeaveEstablishmentUseCaseTest`, `RemoveProfessionalFromEstablishmentUseCaseTest` | ✅ `OpenStatusDerivationIntegrationTest` (sair), `DeleteEstablishmentIntegrationTest` (tirar); ❌ o 409 | ✅ `03d` (204) |
| 50 | Passar a loja: só a alguém da equipe, um pedido por vez; aceite muda o dono, recusa e cancelamento não | ✅ `TransferEstablishmentOwnershipUseCaseTest` | ✅ `OwnershipTransferIntegrationTest` | ✅ `03d` |

## Serviços

| # | Caso | U | I | N |
|---|---|---|---|---|
| 51 | Criar, mudar e apagar, pelo profissional e pelo dono; nome repetido 409; não existe 404 | ✅ `ServiceItemServiceImplTest`, `ProfessionalServiceImplCoverageTest` | ✅ `ServiceItemIntegrationTest` | ✅ `04` |
| 52 | Preço ao cliente e valor recebido: conta que não fecha 422; mudar só o preço apaga o recebido antigo | ✅ `PriceSplitTest`, `ServiceItemServiceImplTest` | ✅ `ServiceItemIntegrationTest` | ✅ `04` |
| 53 | Preço abaixo do mínimo: aviso, sem impedir | ✅ `ServiceItemServiceImplTest` | ✅ `ServiceMinPriceIntegrationTest` | ✅ `27` (só o valor mínimo) |
| 54 | Regra de preço nova: aviso de 7 dias, o preço entra na data, ele recebe o mesmo; ler só registra | ✅ `PricePolicyServiceTest` | ✅ `PricePolicyIntegrationTest` | — |
| 55 | Sinônimo do tipo de serviço acha sem acento; repetido 409; cliente não cria | — | ✅ `ServiceTypeKeywordIntegrationTest` | ✅ `04` |

## Pausas e refeições

| # | Caso | U | I | N |
|---|---|---|---|---|
| 56 | Criar a repetida e a avulsa; duração de 1 a 240; no passado 400; em cima de outra 409; fora do horário 400 | ✅ `ProfessionalIntervalServiceTest` | ✅ `ProfessionalIntervalIntegrationTest`, `IntervalValidationIntegrationTest` | ✅ `12` |
| 57 | Mudar só parte mantém o resto; cliente 403; não existe 404 | ✅ `ProfessionalIntervalServiceTest` | ✅ `IntervalUpdateIntegrationTest` | ✅ `12` |
| 58 | Iniciar conta do toque; duas vezes no dia 409; encerrar sem iniciar 409 | ✅ `ProfessionalIntervalServiceTest` | ✅ `IntervalStartIntegrationTest`, `IntervalFinishIntegrationTest` | ✅ `12` |
| 59 | Pular a refeição do dia e desfazer; já iniciada 409 | ✅ `ProfessionalIntervalServiceTest` | ✅ `IntervalSkipIntegrationTest` | ✅ `12` |
| 60 | Atender durante a refeição encerra só a iniciada | ✅ `ProfessionalIntervalServiceTest` | ✅ `IntervalFinishOnAttendIntegrationTest` | — |
| 61 | Refeição que passou da hora some do dia; “iniciar a próxima” começa a que sobrou | ✅ `ProfessionalIntervalServiceTest` | ✅ `MealModelBIntegrationTest` | ✅ `error tests` (401) |
| 62 | Apagar a pausa: 204; de novo 404 | — | ✅ `IntervalDeleteIntegrationTest` | ✅ `12` |

## Relatórios e apagar a loja

| # | Caso | U | I | N |
|---|---|---|---|---|
| 63 | Relatório da loja, do profissional e do dono; período sem nada zera; loja alheia 403 | — | ✅ `ReportIntegrationTest` | ✅ `03`, `08c`, `27` |
| 64 | Relatório da fila: saídas por motivo e erro da previsão | — | ✅ `QueueReportIntegrationTest` | ✅ `03` |
| 65 | Turno: Fora para Trabalhando abre, voltar a Fora fecha, intervalo não mexe | ✅ `ProfessionalShiftRecorderTest` | ✅ `ReportIntegrationTest` | — |
| 66 | Apagar a loja: senha errada 401; com agendamento ou equipe 409, com a lista | — | ✅ `DeleteEstablishmentIntegrationTest` | ✅ `28` |
| 67 | Apagada: vira “Loja removida”, sai da vitrine e segue legível por id | — | ✅ `DeleteEstablishmentIntegrationTest` | ✅ `19`, `28` |
| 68 | O dono define o horário de hoje num dia fechado, sem atender: a semana não muda, ninguém é posto para trabalhar e a loja abre quando o primeiro profissional começa; “hoje” é o dia da loja, no fuso dela (DEC-487, 502) | — | ✅ `OpenTodayIntegrationTest` | ✅ `08q` |

## Lacunas

- **Caso 49:** o 409 de sair da loja, ou ser tirado, com cliente ativo só tem unidade. Falta provar pela rota.
- **Casos 26 e 29** (nota da loja, próxima abertura e virada da meia-noite): só unidade. A virada pela rota entra com o abrir
  hoje (DEC-473).
- **Rotas fora do Newman:** abrir dias soltos (31), regra de preço (54) e esconder o lembrete da semana (32).
- **Só o 401 no Newman:** foto da loja (8), modo só agenda (42) e “iniciar a próxima” (61).
- **Teste fraco:** `EstablishmentIntegrationTest` e `AffiliationIntegrationTest` são em ordem, um caso usa o resultado do
  anterior; se um falha, os seguintes falham junto.
- O caso 49 e os do Newman cabem em `faltas-de-teste-da-varredura`.
