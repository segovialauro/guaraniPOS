create table tesoreria_cuenta (
    id bigserial primary key,
    empresa_id bigint not null references empresa(id),
    nombre varchar(80) not null,
    banco varchar(80) not null,
    terminacion varchar(4),
    inicial numeric(15,2) not null check (inicial>=0),
    creado_por bigint not null references usuario(id),
    creado timestamptz not null default clock_timestamp(),
    unique (empresa_id,id)
);
create unique index tesoreria_nombre on tesoreria_cuenta(empresa_id,lower(nombre));

create table tesoreria_movimiento (
    id bigserial primary key,
    empresa_id bigint not null references empresa(id),
    origen bigint,
    destino bigint,
    tipo varchar(24) not null,
    monto numeric(15,2) not null check (monto>0),
    concepto varchar(200) not null,
    referencia varchar(100),
    fecha timestamptz not null default clock_timestamp(),
    usuario_id bigint not null references usuario(id),
    solicitud uuid not null,
    caja_id bigint unique references caja_movimiento(id),
    gasto_id bigint references gasto_operativo(id),
    unique (empresa_id,solicitud),
    unique (empresa_id,gasto_id,tipo),
    foreign key (empresa_id,origen) references tesoreria_cuenta(empresa_id,id),
    foreign key (empresa_id,destino) references tesoreria_cuenta(empresa_id,id),
    check (origen is distinct from destino),
    check ((tipo in ('DEPOSITO','RETIRO'))=(caja_id is not null)),
    check ((tipo in ('GASTO','ANULACION_GASTO'))=(gasto_id is not null)),
    check ((tipo='TRANSFERENCIA' and origen is not null and destino is not null)
        or (tipo in ('INGRESO','DEPOSITO','ANULACION_GASTO') and origen is null)
        or (tipo in ('EGRESO','RETIRO','GASTO') and destino is null))
);
create index tesoreria_origen on tesoreria_movimiento(empresa_id,origen,id);
create index tesoreria_destino on tesoreria_movimiento(empresa_id,destino,id);
create index tesoreria_historial on tesoreria_movimiento(empresa_id,id);

create table tesoreria_conciliacion (
    id bigserial primary key,
    empresa_id bigint not null,
    cuenta_id bigint not null,
    fecha timestamptz not null default clock_timestamp(),
    usuario_id bigint not null references usuario(id),
    sistema numeric not null,
    extracto numeric(15,2) not null,
    nota varchar(200),
    ultimo bigint not null,
    solicitud uuid not null,
    unique (empresa_id,solicitud),
    foreign key (empresa_id,cuenta_id) references tesoreria_cuenta(empresa_id,id)
);
create index tesoreria_conciliaciones on tesoreria_conciliacion(empresa_id,cuenta_id,id);

create view tesoreria_saldo as
select c.empresa_id,c.id,c.nombre,c.banco,c.terminacion,c.inicial,
       c.inicial+coalesce(sum(m.importe),0) saldo,coalesce(max(m.id),0) ultimo
from tesoreria_cuenta c left join (
    select empresa_id,id,origen cuenta,-monto importe from tesoreria_movimiento where origen is not null
    union all
    select empresa_id,id,destino,monto from tesoreria_movimiento where destino is not null
) m on m.empresa_id=c.empresa_id and m.cuenta=c.id
group by c.id;
