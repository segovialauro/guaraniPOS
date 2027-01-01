create table auditoria_accion (
    id bigint generated always as identity primary key,
    empresa_id bigint not null references empresa(id),
    usuario_id bigint not null,
    nombre text not null,
    rol text not null,
    fecha timestamptz not null default clock_timestamp(),
    accion text not null,
    referencia text not null,
    anterior text,
    posterior text not null,
    motivo text
);
create index auditoria_empresa_id on auditoria_accion (empresa_id, id desc);
create index auditoria_empresa_fecha on auditoria_accion (empresa_id, fecha desc);
create index auditoria_empresa_usuario on auditoria_accion (empresa_id, usuario_id, fecha desc);
