create table pos_medio (
    empresa_id bigint not null,
    metodo varchar(30) not null check (metodo in ('TRANSFERENCIA','TARJETA_DEBITO','TARJETA_CREDITO','QR')),
    cuenta_id bigint not null,
    tasa numeric(5,2) not null check (tasa >= 0 and tasa < 100),
    primary key (empresa_id,metodo),
    foreign key (empresa_id,cuenta_id) references tesoreria_cuenta(empresa_id,id)
);

create table pos_cobro (
    pago_id bigint primary key references venta_pago(id),
    empresa_id bigint not null,
    cuenta_id bigint not null,
    tasa numeric(5,2) not null,
    foreign key (empresa_id,cuenta_id) references tesoreria_cuenta(empresa_id,id)
);
create index pos_cobro_empresa on pos_cobro(empresa_id);

create table pos_liquidacion (
    movimiento_id bigint not null references tesoreria_movimiento(id),
    pago_id bigint not null references pos_cobro(pago_id),
    bruto numeric(15,2) not null check (bruto <> 0),
    comision numeric(15,2) not null,
    primary key (movimiento_id,pago_id)
);
create index pos_liquidacion_pago on pos_liquidacion(pago_id);

-- Misma distribución acumulativa que Caja. Incluir efectivo antes de filtrar por cuenta.
create view pos_pendiente as
with pagos as (
    select v.empresa_id, v.numero_operacion, p.id, p.metodo_pago, p.monto, p.referencia,
        case when v.estado not in ('CONFIRMADA','DEVUELTA_PARCIAL') then 0
             when v.cuota_cantidad is not null then v.cuota_entrega else v.total end total,
        sum(p.monto) over (partition by v.empresa_id,v.id order by p.id) acumulado,
        sum(p.monto) over (partition by v.empresa_id,v.id) pagado
    from venta v join venta_pago p on p.venta_id=v.id
    where p.metodo_pago <> 'CREDITO_CLIENTE'
), importes as (
    select p.*, c.cuenta_id,c.tasa,
        round(total*acumulado/pagado,2)-round(total*(acumulado-monto)/pagado,2) actual,
        coalesce((select sum(l.bruto) from pos_liquidacion l where l.pago_id=p.id),0) aplicado
    from pagos p join pos_cobro c on c.pago_id=p.id and c.empresa_id=p.empresa_id
    where pagado>0
)
select empresa_id,id,numero_operacion,metodo_pago,referencia,cuenta_id,tasa,actual-aplicado bruto,
    round(actual*tasa/100,2)-round(aplicado*tasa/100,2) comision
from importes where actual<>aplicado;
