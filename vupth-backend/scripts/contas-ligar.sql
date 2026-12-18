-- conta-bate-por-teste (DEC-408): so no banco do testar.sh. Liga o Asaas (falso) e cria um cupom para cada desconto dos casos.
INSERT INTO app_setting (setting_key, setting_value, updated_at) VALUES ('asaas.connected', 'true', now())
  ON CONFLICT (setting_key) DO UPDATE SET setting_value = 'true', updated_at = now();
INSERT INTO campaign (id, code, name, type, visibility, value_amount, starts_at, ends_at)
  SELECT gen_random_uuid(), 'CONTAS' || cents, 'Contas ' || cents, 'DISCOUNT', 'PUBLIC', cents / 100.0, now() - interval '1 day', now() + interval '1 day'
  FROM unnest(ARRAY[100, 290, 1000]) AS cents
  WHERE NOT EXISTS (SELECT 1 FROM campaign WHERE code = 'CONTAS' || cents);
UPDATE campaign SET active = true, ends_at = now() + interval '1 day' WHERE code LIKE 'CONTAS%';
