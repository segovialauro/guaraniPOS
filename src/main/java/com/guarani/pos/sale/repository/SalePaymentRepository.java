package com.guarani.pos.sale.repository;

import com.guarani.pos.sale.model.SalePayment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.math.BigDecimal;
import java.util.List;
import com.guarani.pos.cash.model.CashSession;

public interface SalePaymentRepository extends JpaRepository<SalePayment, Long> {

    interface MethodTotal {
        String getMethod();
        BigDecimal getAmount();
    }

    // Round cumulative shares so even repeated refunds sum exactly to the net sale.
    @Query(value = """
        with paid as (
            select p.metodo_pago, p.monto, case when v.cuota_cantidad is not null then v.cuota_entrega else v.total end as total,
                   sum(p.monto) over (partition by p.venta_id order by p.id) as running_paid,
                   sum(p.monto) over (partition by p.venta_id) as paid_total
            from venta_pago p join venta v on v.id = p.venta_id
            where p.caja_turno_id = :cashSessionId
              and p.metodo_pago <> 'CREDITO_CLIENTE'
              and v.estado in ('CONFIRMADA', 'DEVUELTA_PARCIAL')
        )
        select metodo_pago as method,
               sum(round(total * running_paid / nullif(paid_total, 0), 2)
                 - round(total * (running_paid - monto) / nullif(paid_total, 0), 2)) as amount
        from paid where paid_total > 0 group by metodo_pago
        """, nativeQuery = true)
    List<MethodTotal> netByMethod(Long cashSessionId);

    default void refreshOpenTotals(CashSession cash) {
        if (!"ABIERTA".equals(cash.getEstado())) {
            return;
        }
        var amounts = new java.util.HashMap<String, BigDecimal>();
        for (MethodTotal row : netByMethod(cash.getId())) {
            amounts.put(row.getMethod(), row.getAmount());
        }
        cash.setCashSystem(amounts.getOrDefault("EFECTIVO", BigDecimal.ZERO));
        cash.setTransferSystem(amounts.getOrDefault("TRANSFERENCIA", BigDecimal.ZERO));
        cash.setDebitCardSystem(amounts.getOrDefault("TARJETA_DEBITO", BigDecimal.ZERO));
        cash.setCreditCardSystem(amounts.getOrDefault("TARJETA_CREDITO", BigDecimal.ZERO));
        cash.setQrSystem(amounts.getOrDefault("QR", BigDecimal.ZERO));
        cash.setTotalSystem(amounts.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add));
    }
}
