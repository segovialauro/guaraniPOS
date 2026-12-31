alter table venta
    add column cuota_cantidad integer,
    add column cuota_frecuencia varchar(12),
    add column cuota_tasa numeric(5,2),
    add column cuota_entrega numeric(15,2),
    add column cuota_interes numeric(15,2);
create index idx_pagare_venta on pagare(empresa_id,venta_id) where venta_id is not null;
