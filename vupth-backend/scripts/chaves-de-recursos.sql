-- DEC-569: so no banco do testar.sh. Liga ou desliga (-v ligada=true|false) as chaves de Recursos, para postman/collection.json rodar
-- como no staging com elas ligadas (testar.sh --so-chaves-ligadas).
UPDATE app_feature SET enabled = :ligada, percent = CASE WHEN :ligada THEN 100 ELSE 0 END WHERE feature_key IN ('deixar_agindo', 'encaixe');
