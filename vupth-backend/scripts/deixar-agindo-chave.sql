-- DEC-539: so no banco do testar.sh. Liga ou desliga (-v ligada=true|false) a chave deixar_agindo para postman/deixar-agindo.collection.json.
UPDATE app_feature SET enabled = :ligada, percent = CASE WHEN :ligada THEN 100 ELSE 0 END WHERE feature_key = 'deixar_agindo';
