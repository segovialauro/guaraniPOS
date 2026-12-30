package com.guarani.pos.sale.repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.domain.Pageable;

import com.guarani.pos.sale.model.Sale;
import com.guarani.pos.sale.dto.SalesOperationalCashierSummaryResponse;

public interface SaleRepository extends JpaRepository<Sale, Long> {

    @Query("""
            select b.createdBy.fullName from Budget b
            where b.company.id = :companyId and b.convertedSale.id = :saleId and b.dispatchId is not null
            """)
    Optional<String> orderSeller(Long companyId, Long saleId);

    interface OrderSeller {
        Long getSaleId();
        Long getSellerId();
        String getSellerName();
    }

    @Query("""
            select s.id as saleId, u.id as sellerId, u.fullName as sellerName
            from Budget b join b.convertedSale s join b.createdBy u
            where b.company.id = :companyId and s.company.id = :companyId and u.company.id = :companyId
              and b.dispatchId is not null and s.fecha >= :fromDate and s.fecha < :toDate
            """)
    List<OrderSeller> reportOrderSellers(Long companyId, LocalDateTime fromDate, LocalDateTime toDate);

	List<Sale> findTop20ByCompanyIdOrderByFechaDesc(Long companyId);

	@Query("""
			select distinct s
			from Sale s
			left join fetch s.createdBy u
			left join fetch s.customer
			left join fetch s.details d
			left join fetch d.product p
			where s.company.id = :companyId
			  and s.fecha >= :fromDate
			  and s.fecha < :toDate
			order by s.fecha asc
			""")
	List<Sale> findReportSales(Long companyId, LocalDateTime fromDate, LocalDateTime toDate);

	long countByCompanyId(Long companyId);

	@Query("""
			    select count(s)
			    from Sale s
			    where s.company.id = :companyId
			      and s.fecha >= :startDateTime
			      and s.fecha < :endDateTime
			      and s.estado in ('CONFIRMADA', 'DEVUELTA_PARCIAL')
			""")
	long countByCompanyAndPeriod(Long companyId, LocalDateTime startDateTime, LocalDateTime endDateTime);

	@Query("""
			    select coalesce(sum(s.total), 0)
			    from Sale s
			    where s.company.id = :companyId
			      and s.fecha >= :startDateTime
			      and s.fecha < :endDateTime
			      and s.estado in ('CONFIRMADA', 'DEVUELTA_PARCIAL')
			""")
	BigDecimal sumByCompanyAndPeriod(Long companyId, LocalDateTime startDateTime, LocalDateTime endDateTime);

	Optional<Sale> findByIdAndCompany_Id(Long id, Long companyId);

	@Query("""
			select s
			from Sale s
			left join s.customer c
			where s.company.id = :companyId
			  and s.fecha >= :fromDate
			  and s.fecha < :toDate
			  and (:status = '' or s.estado = :status)
			  and (
			    :queryPattern = ''
			    or upper(s.numeroOperacion) like :queryPattern
			    or upper(coalesce(c.nombre, '')) like :queryPattern
			  )
			order by s.fecha desc
			""")
	List<Sale> findAuditHistory(Long companyId,
			LocalDateTime fromDate,
			LocalDateTime toDate,
			String status,
			String queryPattern,
			Pageable pageable);

	@Query("""
			select new com.guarani.pos.sale.dto.SalesOperationalCashierSummaryResponse(
				u.id,
				coalesce(u.fullName, 'Sin usuario'),
				sum(case when s.estado = 'CONFIRMADA' then 1 else 0 end),
				coalesce(sum(case when s.estado = 'CONFIRMADA' then s.total else 0 end), 0),
				sum(case when s.estado = 'ANULADA' then 1 else 0 end),
				coalesce(sum(case when s.estado = 'ANULADA' then s.total else 0 end), 0),
				sum(case when s.estado = 'DEVUELTA_PARCIAL' then 1 else 0 end),
				coalesce(sum(case when s.estado = 'DEVUELTA_PARCIAL' then s.returnTotal else 0 end), 0),
				sum(case when s.estado = 'DEVUELTA_TOTAL' then 1 else 0 end),
				coalesce(sum(case when s.estado = 'DEVUELTA_TOTAL' then s.returnTotal else 0 end), 0)
			)
			from Sale s
			left join s.createdBy u
			where s.company.id = :companyId
			  and s.fecha >= :fromDate
			  and s.fecha < :toDate
			group by u.id, u.fullName
			order by u.fullName asc
			""")
	List<SalesOperationalCashierSummaryResponse> summarizeOperationalByCashier(
			Long companyId,
			LocalDateTime fromDate,
			LocalDateTime toDate);

}
