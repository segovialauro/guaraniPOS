alter table pagare add column refinanciado_de bigint references pagare(id);
create index idx_pagare_origen on pagare(refinanciado_de) where refinanciado_de is not null;

create table cobranza_gestion (
    id bigserial primary key,
    pagare_id bigint not null references pagare(id),
    usuario_id bigint not null references usuario(id),
    fecha timestamptz not null default current_timestamp,
    tipo varchar(20) not null,
    detalle varchar(600) not null,
    saldo numeric(15,2) not null,
    compromiso_fecha date,
    compromiso_monto numeric(15,2),
    cierre varchar(20)
);
create index idx_gestion_pagare on cobranza_gestion(pagare_id,id);
create unique index uq_compromiso_abierto on cobranza_gestion(pagare_id)
    where compromiso_fecha is not null and cierre is null;
