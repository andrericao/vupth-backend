UPDATE app_setting SET setting_value = 'false', updated_at = now() WHERE setting_key = 'asaas.connected';
UPDATE campaign SET active = false WHERE code LIKE 'CONTAS%';
