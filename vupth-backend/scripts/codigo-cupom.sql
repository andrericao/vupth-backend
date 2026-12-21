-- DEC-439: so no banco do testar.sh. O cupom da simulacao "celular descarregado" (postman/codigo-de-inicio.collection.json).
INSERT INTO campaign (id, code, name, type, visibility, value_amount, starts_at, ends_at)
  SELECT gen_random_uuid(), 'CODIGO500', 'Codigo de inicio', 'DISCOUNT', 'PUBLIC', 5.00, now() - interval '1 day', now() + interval '1 day'
  WHERE NOT EXISTS (SELECT 1 FROM campaign WHERE code = 'CODIGO500');
UPDATE campaign SET active = true, ends_at = now() + interval '1 day' WHERE code = 'CODIGO500';
