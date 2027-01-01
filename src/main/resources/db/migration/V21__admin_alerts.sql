create table alerta_config (
    empresa_id bigint primary key references empresa(id),
    descuento int not null check (descuento between 1 and 100),
    anulaciones int not null check (anulaciones between 1 and 1000),
    diferencia bigint not null check (diferencia between 1 and 9999999999999),
    retiro bigint not null check (retiro between 1 and 9999999999999),
    precio int not null check (precio between 1 and 1000)
);

create table alerta_admin (
    accion_id bigint primary key references auditoria_accion(id),
    empresa_id bigint not null references empresa(id),
    tipo text not null,
    valor numeric not null,
    umbral bigint not null,
    revisada timestamptz,
    responsable text
);
create index alerta_empresa_estado on alerta_admin (empresa_id, (revisada is null), accion_id desc);
create index alerta_anulaciones on auditoria_accion (empresa_id, usuario_id, fecha)
    where accion = 'Venta anulada';
