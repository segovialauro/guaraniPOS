-- Historical product costs cannot be reconstructed from today's catalog.
alter table venta_detalle add column costo_unitario_venta numeric(15,2);

create table gasto_operativo (
    id bigserial primary key,
    empresa_id bigint not null references empresa(id),
    registrado_por bigint not null references usuario(id),
    fecha date not null,
    categoria varchar(30) not null,
    concepto varchar(160) not null,
    monto numeric(15,2) not null check (monto > 0),
    solicitud uuid not null,
    anulado_por bigint references usuario(id),
    anulado_en timestamptz,
    unique (empresa_id, solicitud)
);
create index ix_gasto_periodo on gasto_operativo(empresa_id, fecha);
create index if not exists ix_venta_finanzas on venta(empresa_id, fecha);
