-- limpar-sementes-da-producao (BAK-1), CONSOLE SQL DO RAILWAY: so com o "pode" do Andre, depois da 1-listar.sql (travas = 0).
-- Backup de menos de 24 h antes. Uma transacao so: qualquer erro desfaz tudo. Apaga as lojas, perfis, atendimentos e contas de semente
-- (e-mail @seed.dev) com as linhas dependentes, na ordem de ops/limpar-lojas-teste/console/3-gravar.sql. As contas saem anonimizadas
-- como o "excluir conta" do app. Depois, rode a 1-listar.sql de novo: lojas_que_saem = 0, contas_que_saem = 0 (contas ja anonimizadas
-- nao casam mais com @seed.dev).
-- Ensaio: cole "BEGIN;" antes e "ROLLBACK;" depois do bloco; as mesmas travas e contagens valem e nada fica gravado.
DO $$
DECLARE
  lojas0 bigint; prof0 bigint; att0 bigint;
BEGIN
  CREATE TEMP TABLE conta_sai ON COMMIT DROP AS
    SELECT id FROM base_user WHERE lower(email) LIKE '%@seed.dev' AND deleted_at IS NULL;
  CREATE TEMP TABLE conta_alvo ON COMMIT DROP AS SELECT id FROM conta_sai;
  CREATE TEMP TABLE alvo_est ON COMMIT DROP AS
    SELECT id FROM establishment
    WHERE lower(trim(name)) <> 'vupth demo'
      AND (id IN ('6908671e-aa13-7cfa-d99c-fea4a4102d66', '6c0e76f9-631b-1f6f-21c5-ddb8b9a21972',
                  '07c4550f-027c-510e-add7-cc35591ca385', '4143d102-c041-55a1-bb53-0b6407708a9b')
           OR owner_id IN (SELECT id FROM conta_sai));
  CREATE TEMP TABLE alvo_prof ON COMMIT DROP AS
    SELECT id FROM professional WHERE establishment_id IN (SELECT id FROM alvo_est) OR id IN (SELECT id FROM conta_sai);
  CREATE TEMP TABLE alvo_att ON COMMIT DROP AS
    SELECT id FROM attendance WHERE establishment_id IN (SELECT id FROM alvo_est) OR professional_id IN (SELECT id FROM alvo_prof);
  -- travas: nada de gente ou loja real pode ser tocado
  IF EXISTS (SELECT 1 FROM attendance WHERE id IN (SELECT id FROM alvo_att) AND client_id NOT IN (SELECT id FROM conta_sai))
     OR EXISTS (SELECT 1 FROM attendance WHERE id NOT IN (SELECT id FROM alvo_att)
                  AND (client_id IN (SELECT id FROM conta_sai) OR professional_id IN (SELECT id FROM conta_sai)))
     OR EXISTS (SELECT 1 FROM establishment WHERE id IN (SELECT id FROM alvo_est) AND owner_id NOT IN (SELECT id FROM conta_sai))
     OR EXISTS (SELECT 1 FROM establishment WHERE id NOT IN (SELECT id FROM alvo_est) AND owner_id IN (SELECT id FROM conta_sai))
     OR EXISTS (SELECT 1 FROM user_roles WHERE base_user_id IN (SELECT id FROM conta_sai) AND role_type = 'ADMIN') THEN
    RAISE EXCEPTION 'PAREI: a semente tocaria dado real (atendimento, loja ou conta ADMIN; ou deixaria loja, como a Vupth Demo, com dono de semente). Nada foi apagado.';
  END IF;
  SELECT count(*) INTO lojas0 FROM establishment;
  SELECT count(*) INTO prof0 FROM professional;
  SELECT count(*) INTO att0 FROM attendance;

  -- dependentes dos atendimentos
  DELETE FROM attendance_service_item   WHERE attendance_id IN (SELECT id FROM alvo_att);
  DELETE FROM attendance_locked_intervals WHERE attendance_id IN (SELECT id FROM alvo_att);
  DELETE FROM attendance_rating         WHERE attendance_id IN (SELECT id FROM alvo_att);
  DELETE FROM queue_swap_request        WHERE target_attendance_id IN (SELECT id FROM alvo_att) OR proposer_attendance_id IN (SELECT id FROM alvo_att);
  DELETE FROM app_ledger                WHERE attendance_id IN (SELECT id FROM alvo_att);
  DELETE FROM client_absence            WHERE attendance_id IN (SELECT id FROM alvo_att);
  DELETE FROM coupon_credit             WHERE attendance_id IN (SELECT id FROM alvo_att);
  DELETE FROM referral_credit           WHERE attendance_id IN (SELECT id FROM alvo_att);
  DELETE FROM professional_debt         WHERE attendance_id IN (SELECT id FROM alvo_att) OR professional_id IN (SELECT id FROM alvo_prof);
  -- a multa nascida num atendimento do alvo sai; a de outro lugar que so foi cobrada aqui volta a ficar pendente
  DELETE FROM client_penalty_event      WHERE attendance_id IN (SELECT id FROM alvo_att);
  UPDATE client_penalty_event SET charged_attendance_id = NULL WHERE charged_attendance_id IN (SELECT id FROM alvo_att);
  DELETE FROM cut_request    WHERE establishment_id IN (SELECT id FROM alvo_est) OR professional_id IN (SELECT id FROM alvo_prof)
                                OR resulting_attendance_id IN (SELECT id FROM alvo_att);
  DELETE FROM swap_offer     WHERE establishment_id IN (SELECT id FROM alvo_est) OR professional_id IN (SELECT id FROM alvo_prof)
                                OR resulting_attendance_id IN (SELECT id FROM alvo_att) OR requester_attendance_id IN (SELECT id FROM alvo_att);
  DELETE FROM fit_in_request WHERE establishment_id IN (SELECT id FROM alvo_est) OR professional_id IN (SELECT id FROM alvo_prof)
                                OR resulting_attendance_id IN (SELECT id FROM alvo_att);
  DELETE FROM attendance WHERE id IN (SELECT id FROM alvo_att);

  -- dependentes dos profissionais
  DELETE FROM service_item              WHERE professional_id IN (SELECT id FROM alvo_prof);
  DELETE FROM professional_intervals    WHERE professional_id IN (SELECT id FROM alvo_prof);
  DELETE FROM professional_weekly_hours WHERE professional_id IN (SELECT id FROM alvo_prof);
  DELETE FROM professional_date_hours   WHERE professional_id IN (SELECT id FROM alvo_prof);
  DELETE FROM professional_shift        WHERE professional_id IN (SELECT id FROM alvo_prof) OR establishment_id IN (SELECT id FROM alvo_est);
  DELETE FROM affiliation_request       WHERE professional_id IN (SELECT id FROM alvo_prof) OR establishment_id IN (SELECT id FROM alvo_est);
  DELETE FROM ownership_transfer        WHERE establishment_id IN (SELECT id FROM alvo_est) OR to_professional_id IN (SELECT id FROM alvo_prof);
  DELETE FROM professional WHERE id IN (SELECT id FROM alvo_prof);

  -- dependentes da loja
  DELETE FROM establishment_services     WHERE establishment_id IN (SELECT id FROM alvo_est);
  DELETE FROM establishment_addresses    WHERE establishment_id IN (SELECT id FROM alvo_est);
  DELETE FROM establishment_weekly_hours WHERE establishment_id IN (SELECT id FROM alvo_est);
  DELETE FROM establishment_date_hours   WHERE establishment_id IN (SELECT id FROM alvo_est);
  DELETE FROM email_invitation           WHERE establishment_id IN (SELECT id FROM alvo_est);
  DELETE FROM test_run_store             WHERE establishment_id IN (SELECT id FROM alvo_est);
  DELETE FROM test_run                   WHERE establishment_id IN (SELECT id FROM alvo_est);
  DELETE FROM establishment WHERE id IN (SELECT id FROM alvo_est);

  -- contas: perdem os papeis de dono e profissional e o perfil de dono (as lojas e o perfil de profissional ja sairam acima)
  DELETE FROM owner WHERE id IN (SELECT id FROM conta_alvo)
    AND NOT EXISTS (SELECT 1 FROM establishment e WHERE e.owner_id = owner.id);
  DELETE FROM user_roles WHERE base_user_id IN (SELECT id FROM conta_alvo) AND role_type IN ('OWNER', 'PROFESSIONAL');
  -- as que saem: o mesmo desmonte do "excluir conta" (ledger da LGPD, para a exclusao sobreviver a um restore do backup)
  INSERT INTO account_deletion_ledger (id_hash, deleted_at)
    SELECT encode(sha256(id::text::bytea), 'hex'), now() FROM conta_sai
    ON CONFLICT (id_hash) DO NOTHING;
  DELETE FROM device_token WHERE user_id IN (SELECT id FROM conta_sai);
  DELETE FROM refresh_token WHERE base_user_id IN (SELECT id FROM conta_sai);
  DELETE FROM password_reset_code WHERE user_id IN (SELECT id FROM conta_sai);
  DELETE FROM account_deletion_token WHERE user_id IN (SELECT id FROM conta_sai);
  DELETE FROM user_roles WHERE base_user_id IN (SELECT id FROM conta_sai);
  CREATE TEMP TABLE sai_addresses ON COMMIT DROP AS
    SELECT address_id FROM user_addresses WHERE user_id IN (SELECT id FROM conta_sai);
  DELETE FROM user_addresses WHERE user_id IN (SELECT id FROM conta_sai);
  DELETE FROM addresses WHERE id IN (SELECT address_id FROM sai_addresses);
  UPDATE base_user u SET
      first_name = substr(md5(random()::text || clock_timestamp()::text), 1, 12), last_name = substr(md5(random()::text || clock_timestamp()::text), 1, 12), nickname = NULL,
      email = md5(random()::text || clock_timestamp()::text) || '@deleted.invalid', phone = NULL, birth_date = NULL, gender = NULL,
      profile_image_url = NULL, password = md5(random()::text) || md5(random()::text),
      pix_key_type = NULL, pix_key = NULL, pix_holder_name = NULL, cpf = NULL,
      is_active = FALSE, deleted_at = now()
  WHERE u.id IN (SELECT id FROM conta_sai);

  IF EXISTS (SELECT 1 FROM establishment WHERE id IN (SELECT id FROM alvo_est))
     OR EXISTS (SELECT 1 FROM base_user WHERE lower(email) LIKE '%@seed.dev') THEN
    RAISE EXCEPTION 'PAREI: sobrou loja ou conta de semente. Nada foi gravado.';
  END IF;
END $$;
