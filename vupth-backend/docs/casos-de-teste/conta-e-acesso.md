# Casos de teste — conta e acesso (DEC-446)

Recurso: criar a conta, entrar, renovar e encerrar a sessão, recuperar a senha, mudar os dados, ler os termos, desativar e
apagar a conta. O login do Painel (2º fator e sessão) fica no recurso Painel.
Rotas: `/auth/register|login|refresh|logout|forgot-password|reset-password`, `/auth/web/refresh|logout`,
`/auth/account-deletion/request|{token}|confirm`, `/profile/me`, `/profile/general-infos`, `/profile/update-email/me`,
`/profile/update-password/me`, `/profile/me/photo`, `/profile/me/terms-reading`, `/profile/deactivate/me`,
`/profile/reactivate/me`, `/profile/delete/me`, `/users/me/addresses`.
Regras: senha de 6 a 64 (DEC-79), código de senha só no e-mail (DEC-2), sair encerra a sessão na hora (DEC-419), termos
(DEC-323, 324, 360), exclusão que anonimiza (DEC-216, 219), retenção (DEC-217), telefone cifrado (DEC-181).

Colunas: **U** = unidade, **I** = integração (mvn), **N** = Newman (`postman/collection.json`, pasta indicada).
✅ coberto, ❌ falta, — não se aplica ou não tem nesse nível (o caso está coberto em outra coluna).

## Cadastro e login

| # | Caso | U | I | N |
|---|---|---|---|---|
| 1 | Cadastrar: 201, papel CLIENT, senha guardada só como hash | ✅ `RegisterUseCaseTest` | ✅ `AuthIntegrationTest` | ✅ `01` |
| 2 | E-mail repetido 409; e-mail inválido ou nulo 422; corpo quebrado 400; cada um com o seu código | ✅ `RegisterUseCaseTest` (repetido) | ✅ `AuthIntegrationTest`, `AuthErrorCodesIntegrationTest` | ✅ `error tests` (e-mail inválido) |
| 3 | Senha de 6 a 64: curta e longa com códigos próprios; 54 caracteres cadastra e entra | ✅ `PasswordPolicyTest` | ✅ `PasswordLimitIntegrationTest` | ✅ `error tests` (curta) |
| 4 | Entrar: 200 com os dois tokens; senha errada 401; e-mail sem conta com código próprio | ✅ `LoginUseCaseTest` | ✅ `AuthIntegrationTest`, `AuthErrorCodesIntegrationTest` | ✅ `01`, `error tests` (senha errada) |
| 5 | Muitas tentativas do mesmo IP: 429 com `Retry-After`; IP forjado no cabeçalho não escapa | ✅ `AuthRateLimitFilterTest` | — | — |
| 6 | Sem token 401 `TOKEN_MISSING`; vencido `TOKEN_EXPIRED`; inválido `TOKEN_INVALID`, sem mensagem interna | ✅ `JsonBearerEntryPointTest` | ✅ `AuthErrorCodesIntegrationTest` (só o 401) | ✅ `error tests` (sem token) |
| 7 | O login e a renovação gravam IP, porta e hora; login que falha não grava; sai depois de 6 meses | ✅ `AccessLogServiceTest` | ✅ `AccessLogIntegrationTest` | — |

## Sessão

| # | Caso | U | I | N |
|---|---|---|---|---|
| 8 | Renovar: tokens novos; refresh desconhecido ou vencido 401 | ✅ `RefreshTokenUseCaseTest`, `RefreshTokenGraceWindowTest` | ✅ `AuthIntegrationTest` | ✅ `02`, `03` |
| 9 | Duas renovações com o mesmo refresh: a segunda recebe o sucessor; passada a folga, 401 | ✅ `RefreshTokenGraceWindowTest` | ✅ `MultiDeviceSessionIntegrationTest` (na folga) | — |
| 10 | Dois aparelhos: entrar no segundo não derruba o primeiro; sair derruba só o próprio | — | ✅ `MultiDeviceSessionIntegrationTest` | — |
| 11 | DEC-419: saiu, o token de acesso e o refresh dão 401 na hora, também com refresh já trocado ou sem corpo | ✅ `EndedSessionTest` | ✅ `MultiDeviceSessionIntegrationTest` | ✅ `99` |
| 12 | Login da web por cookie: ligado, token fora do corpo e escrita só com o CSRF; desligado, rotas 404 | ✅ `WebCookieAuthDomainTest` (domínio) | ✅ `WebCookieAuthEnabledIntegrationTest`, `WebCookieAuthDisabledIntegrationTest` | ✅ `01` (desligado) |

## Senha esquecida

| # | Caso | U | I | N |
|---|---|---|---|---|
| 13 | Pedir o código: e-mail com conta 200 e envio; sem conta 404 `EMAIL_NOT_FOUND`; em branco 422 | ✅ `PasswordResetUseCasesTest` | ✅ `ForgotPasswordIntegrationTest` | ✅ `01` (200, 404) |
| 14 | O código não vai ao log (DEC-2); falha do envio não aparece ao usuário | ✅ `NoOpEmailSenderTest`, `PasswordResetUseCasesTest` | — | — |
| 15 | Trocar com o código: a senha nova entra, a antiga não, o código não serve de novo | ✅ `PasswordResetUseCasesTest` | ✅ `ForgotPasswordIntegrationTest` | — (o código só vai no e-mail) |
| 16 | Código errado 400 sem dizer se a conta existe; erros demais queimam o código; vencido recusado | ✅ `PasswordResetUseCasesTest` | ✅ `ForgotPasswordIntegrationTest` (errado) | ✅ `01` (errado) |
| 17 | Senha redefinida derruba as sessões antigas e avisa o dono por e-mail | ✅ `PasswordResetUseCasesTest` | — | — |

## Dados da conta

| # | Caso | U | I | N |
|---|---|---|---|---|
| 18 | Mudar nome, apelido, gênero e nascimento; idade de 12 a 100; apelido em branco limpa, acima de 50 dá 422 | ✅ `BaseUserTest` | ✅ `ProfileIntegrationTest`, `ProfileNicknameIntegrationTest` | ✅ `01`, `06` |
| 19 | Trocar o e-mail: 200; o mesmo 400; o de outra conta 409 `EMAIL_NOT_AVAILABLE`; em branco 422; aviso ao e-mail antigo | ✅ `UpdateProfileUseCasesTest`, `AccountSecurityNotifierTest` | ✅ `ProfileIntegrationTest`, `UpdateEmailTakenIntegrationTest` | ✅ `11` |
| 20 | Trocar a senha: exige a atual (401 `CURRENT_PASSWORD_INVALID`); aviso por e-mail | ✅ `UpdateProfileUseCasesTest`, `AccountSecurityNotifierTest` | ✅ `ProfileIntegrationTest` | ✅ `11` |
| 21 | Foto: PNG, JPEG ou WebP pelos bytes, até 2 MB; trocar apaga a anterior; sem o armazenamento, 503 | ✅ `ProfilePhotoServiceTest` | ✅ `ProfilePhotoIntegrationTest`, `ProfilePhotoUnconfiguredIntegrationTest` | ✅ `error tests` (401) |
| 22 | Endereços do cliente: o primeiro vira o principal; trocar e remover mantêm um principal | ✅ `BaseUserTest` | ✅ `UserAddressIntegrationTest` | — |
| 23 | O telefone fica cifrado no banco e volta em claro no perfil (DEC-181) | — | ✅ `PersonalDataEncryptionIntegrationTest` | — |
| 24 | Ninguém consulta outra conta por e-mail ou id: 401 sem token, 403 com token | — | ✅ `BaseUserIntegrationTest` | — |

## Termos

| # | Caso | U | I | N |
|---|---|---|---|---|
| 25 | Conta nova nasce com a versão atual lida; com a versão exigida nova, a conta antiga precisa ler | ✅ `TermsReadingAssertTest` | ✅ `TermsReadingIntegrationTest` | ✅ `11` |
| 26 | Sem ler: fila, agendamento, pedido, Trabalhando e abrir a loja dão 409 `TERMS_NOT_READ`; leu, passa | ✅ `TermsReadingAssertTest` | ✅ `TermsPendingIntegrationTest` | — |
| 27 | “Li” com versão velha 409 `TERMS_VERSION_OUTDATED`; sem versão 422; sem token 401 | — | ✅ `TermsReadingIntegrationTest` | ✅ `11` (409) |

## Desativar e apagar

| # | Caso | U | I | N |
|---|---|---|---|---|
| 28 | Desativar com a senha: entra, só consulta (escrever 403 `ACCOUNT_DEACTIVATED`); reativar volta | — | ✅ `DeactivateAccountIntegrationTest` | ✅ `22` |
| 29 | Desativar com vez na fila 409; do dono, a loja sai da vitrine e volta ao reativar | — | ✅ `DeactivateAccountIntegrationTest` | — |
| 30 | Apagar exige a senha: sem corpo 400, sem senha 422, errada 401 e a conta continua | — | ✅ `AccountDeletionIntegrationTest` | ✅ `19` |
| 31 | Apagar com compromisso vivo 409; dono com loja 409 `OWNER_MUST_TRANSFER` | — | ✅ `AccountDeletionIntegrationTest` | ✅ `19` |
| 32 | Apagada: dados anonimizados, atendimento preservado para o profissional, token e senha antiga recusados, e-mail livre | ✅ `BaseUserTest` | ✅ `AccountDeletionIntegrationTest` | ✅ `19`, `28` |
| 33 | `still_professional` diz se a conta ainda atendia em outra loja | — | ✅ `StillProfessionalOnDeleteIntegrationTest` | ✅ `19`, `28` |
| 34 | Pela página, com link: e-mail sem conta também dá 202; o link vale uma vez; pedido novo invalida o anterior; 5 senhas erradas o encerram (410) | ✅ `AccountDeletionLinkMaskTest` (máscara) | ✅ `AccountDeletionLinkIntegrationTest` | ✅ `21` (202, 422, 410) |
| 35 | Restaurar um backup não traz de volta quem apagou a conta | ✅ `AccountDeletionLedgerEntryTest` | ✅ `DeletionSurvivesRestoreIntegrationTest` | — |

## Lacunas

- **Rota antiga `POST /profile/register`:** nenhum teste a chama. A proposta de apagar, se nenhum app usar, já está na
  varredura de QA (DEC-481).
- **Caso 5** (limite por IP): só unidade. Falta provar que o filtro está ligado na rota de verdade.
- **Caso 17:** só unidade. Falta provar pela rota que o refresh antigo dá 401 depois de redefinir a senha.
- **Caso 9:** o reuso fora da folga só tem unidade.
- **Teste fraco:** `ProfileIntegrationTest` depende do login do primeiro caso; se ele falha, os outros são pulados.
- **Caso 22:** a integração só cobre o caminho feliz. Falta o endereço de outra pessoa ser recusado.
- Os cinco últimos pontos cabem em `faltas-de-teste-da-varredura`.
