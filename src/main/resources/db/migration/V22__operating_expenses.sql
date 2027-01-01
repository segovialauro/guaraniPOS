create table gasto_categoria (
    empresa_id bigint not null references empresa(id),
    nombre varchar(30) not null,
    primary key (empresa_id,nombre)
);
create table gasto_presupuesto (
    empresa_id bigint not null references empresa(id),
    mes date not null check (extract(day from mes)=1),
    monto numeric(15,2) not null check (monto>0),
    primary key (empresa_id,mes)
);
create table gasto_recurrente (
    id bigserial primary key,
    empresa_id bigint not null references empresa(id),
    categoria varchar(30) not null,
    concepto varchar(160) not null,
    monto numeric(15,2) not null check (monto>0),
    inicio date not null,
    fin date,
    unique (empresa_id,id)
);
create unique index gasto_recurrente_activo on gasto_recurrente(empresa_id,categoria,lower(concepto)) where fin is null;

alter table gasto_operativo
    add column medio varchar(12) not null default 'SIN_DEFINIR' check (medio in ('SIN_DEFINIR','CAJA','BANCO')),
    add column comprobante varchar(100),
    add column movimiento_id bigint unique references caja_movimiento(id),
    add column recurrente_id bigint,
    add constraint gasto_plantilla foreign key (empresa_id,recurrente_id) references gasto_recurrente(empresa_id,id),
    add constraint gasto_caja check ((medio='CAJA')=(movimiento_id is not null));

create unique index gasto_periodo_unico on gasto_operativo
    (empresa_id,recurrente_id, date_trunc('month',fecha::timestamp))
    where recurrente_id is not null and anulado_en is null;
