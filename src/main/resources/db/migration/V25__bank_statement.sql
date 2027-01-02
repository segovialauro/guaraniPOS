alter table tesoreria_movimiento add column fecha_extracto date;
create index tesoreria_referencia on tesoreria_movimiento(empresa_id,lower(trim(referencia))) where referencia is not null;
