package com.guarani.pos.pagare.repository;

import com.guarani.pos.pagare.model.Pagare;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface PagareRepository extends JpaRepository<Pagare, Long> {

    List<Pagare> findByCompanyIdAndSaleIdOrderByFechaVencimientoAsc(Long companyId, Long saleId);

    @Query("select coalesce(sum(p.saldo),0) from Pagare p where p.company.id=:company and p.customer.id=:customer and p.estado not in ('ANULADO','PAGADO') and p.saldo>0")
    java.math.BigDecimal outstanding(Long company, Long customer);

    interface Portfolio {
        java.math.BigDecimal getBalance();
        java.math.BigDecimal getOverdue();
        java.math.BigDecimal getUpcoming();
    }

    @Query("""
            select coalesce(sum(p.saldo),0) as balance,
                   coalesce(sum(case when p.fechaVencimiento < :today then p.saldo else 0 end),0) as overdue,
                   coalesce(sum(case when p.fechaVencimiento between :today and :endDate then p.saldo else 0 end),0) as upcoming
            from Pagare p where p.company.id=:company and p.saldo>0 and p.estado not in ('ANULADO','PAGADO')
            """)
    Portfolio totals(Long company, LocalDate today, LocalDate endDate);

	List<Pagare> findTop20ByCompanyIdOrderByFechaEmisionDesc(Long companyId);

	Optional<Pagare> findByIdAndCompanyId(Long id, Long companyId);

	long countByCompanyId(Long companyId);

	@Query("""
			    select count(p)
			    from Pagare p
			    where p.company.id = :companyId
			      and p.fechaVencimiento < :today
			      and p.saldo > 0
			      and p.estado <> 'PAGADO'
			      and p.estado <> 'ANULADO'
			""")
	long countOverdue(Long companyId, LocalDate today);

	@Query("""
			select p
			from Pagare p
			join fetch p.customer c
			left join fetch p.sale
			left join fetch p.pagos
			where p.company.id = :companyId
			  and p.fechaEmision >= :fromDate
			  and p.fechaEmision <= :toDate
			  and (:status = '' or p.estado = :status)
			  and (:queryPattern = '' or upper(p.numeroPagare) like :queryPattern or upper(coalesce(c.nombre, '')) like :queryPattern)
			order by p.fechaEmision desc, p.id desc
			""")
	List<Pagare> search(Long companyId, LocalDate fromDate, LocalDate toDate, String status, String queryPattern);

}
