-- limpar-sementes-da-producao (BAK-1). CONSOLE SQL DO RAILWAY, SO LEITURA. Nada e gravado.
-- A semente do Liquibase (012-seed-data.yaml) cria: 4 lojas (Barbearia do Ricardo, Studio Beleza Total, Salao Nova Era,
-- Barbearia Icarai), 1 dono, 5 profissionais e 8 clientes, todos com e-mail @seed.dev, mais servicos e enderecos.
-- Rode as consultas uma a uma e mande o resultado ao orquestrador.

-- 1A: as lojas de semente (por id e por dono). Os nomes podem ter sido trocados na producao; vale o id.
SELECT e.id, e.name, e.created_at, e.current_open_status AS aberta_ou_fechada,
       (SELECT count(*) FROM professional p WHERE p.establishment_id = e.id) AS profissionais,
       (SELECT count(*) FROM attendance a WHERE a.establishment_id = e.id) AS atendimentos
FROM establishment e
WHERE lower(trim(e.name)) <> 'vupth demo' AND (e.id IN ('6908671e-aa13-7cfa-d99c-fea4a4102d66', '6c0e76f9-631b-1f6f-21c5-ddb8b9a21972',
               '07c4550f-027c-510e-add7-cc35591ca385', '4143d102-c041-55a1-bb53-0b6407708a9b')
   OR e.owner_id IN (SELECT id FROM base_user WHERE lower(email) LIKE '%@seed.dev'))
ORDER BY e.name;

-- 1B: as contas de semente (e-mail @seed.dev), com os papeis.
SELECT u.id, u.email, u.first_name, u.deleted_at,
       (SELECT string_agg(r.role_type::text, ',') FROM user_roles r WHERE r.base_user_id = u.id) AS papeis
FROM base_user u WHERE lower(u.email) LIKE '%@seed.dev' ORDER BY u.email;

-- 1C: o que sairia e as TRAVAS (todas tem de ser 0; diferente de 0 = PARE e avise o Backend).
WITH conta AS (SELECT id FROM base_user WHERE lower(email) LIKE '%@seed.dev'),
alvo_est AS (SELECT id FROM establishment
             WHERE lower(trim(name)) <> 'vupth demo' AND (id IN ('6908671e-aa13-7cfa-d99c-fea4a4102d66', '6c0e76f9-631b-1f6f-21c5-ddb8b9a21972',
                          '07c4550f-027c-510e-add7-cc35591ca385', '4143d102-c041-55a1-bb53-0b6407708a9b')
                OR owner_id IN (SELECT id FROM conta))),
alvo_prof AS (SELECT id FROM professional WHERE establishment_id IN (SELECT id FROM alvo_est) OR id IN (SELECT id FROM conta)),
alvo_att AS (SELECT id, client_id, payment_status FROM attendance
             WHERE establishment_id IN (SELECT id FROM alvo_est) OR professional_id IN (SELECT id FROM alvo_prof))
SELECT
  (SELECT count(*) FROM establishment)                                  AS lojas_hoje,
  (SELECT count(*) FROM alvo_est)                                       AS lojas_que_saem,
  (SELECT count(*) FROM alvo_prof)                                      AS perfis_de_profissional_que_saem,
  (SELECT count(*) FROM conta)                                          AS contas_que_saem,
  (SELECT count(*) FROM alvo_att)                                       AS atendimentos_que_saem,
  (SELECT count(*) FROM alvo_att WHERE payment_status = 'PAID')         AS atendimentos_pagos_que_saem,
  (SELECT count(*) FROM alvo_att WHERE client_id NOT IN (SELECT id FROM conta)) AS trava_atendimento_de_cliente_real,
  (SELECT count(*) FROM attendance WHERE id NOT IN (SELECT id FROM alvo_att)
       AND (client_id IN (SELECT id FROM conta) OR professional_id IN (SELECT id FROM conta))) AS trava_atendimento_de_semente_em_loja_real,
  (SELECT count(*) FROM conta c WHERE EXISTS (SELECT 1 FROM user_roles r WHERE r.base_user_id = c.id AND r.role_type = 'ADMIN')) AS trava_admin,
  (SELECT count(*) FROM establishment WHERE id IN (SELECT id FROM alvo_est) AND owner_id NOT IN (SELECT id FROM conta)) AS trava_loja_de_dono_real,
  (SELECT count(*) FROM establishment WHERE id NOT IN (SELECT id FROM alvo_est) AND owner_id IN (SELECT id FROM conta)) AS trava_loja_que_fica_com_dono_de_semente;

-- 1D: o changelog (para conferir depois: as linhas ficam, e certo; so o SeedGuard as conta).
SELECT id, author, dateexecuted FROM databasechangelog
WHERE author = 'vupth-seed' OR id LIKE 'seed-%' OR id LIKE '012-%seed%' ORDER BY dateexecuted;
