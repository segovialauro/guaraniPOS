package com.guarani.pos.purchase.repository;

import com.guarani.pos.purchase.model.Purchase;
import java.math.BigDecimal;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface PurchaseRepository extends JpaRepository<Purchase, Long> {

    List<Purchase> findTop50ByCompanyIdOrderByPurchaseDateDescCreatedAtDesc(Long companyId);

    @Query("""
            select d from PurchaseDetail d join fetch d.purchase p join fetch p.supplier s join fetch d.product a
            where p.company.id=:companyId and a.company.id=:companyId and s.company.id=:companyId
              and p.purchaseType='ORDEN' and p.status <> 'ANULADA'
              and p.receiptStatus in ('PENDIENTE','RECIBIDA_PARCIAL') and d.receivedQuantity < d.quantity
            order by p.purchaseDate, p.id, d.id
            """)
    List<com.guarani.pos.purchase.model.PurchaseDetail> pendingReceipts(Long companyId);

    Optional<Purchase> findByIdAndCompanyId(Long id, Long companyId);

    @Query("""
            select p
            from Purchase p
            join p.supplier s
            where p.company.id = :companyId
              and (:status = '' or upper(p.status) = :status)
              and (:fromDate is null or p.purchaseDate >= :fromDate)
              and (:toDate is null or p.purchaseDate <= :toDate)
              and (:q = '' or upper(p.invoiceNumber) like :q or upper(s.name) like :q or upper(coalesce(s.ruc, '')) like :q)
            order by p.purchaseDate desc, p.createdAt desc
            """)
    List<Purchase> search(Long companyId, String status, LocalDate fromDate, LocalDate toDate, String q);

    @Query("""
            select coalesce(sum(p.total), 0)
            from Purchase p
            where p.company.id = :companyId
              and p.purchaseDate between :fromDate and :toDate
              and p.status <> 'ANULADA'
            """)
    java.math.BigDecimal sumTotalByDateRange(Long companyId, LocalDate fromDate, LocalDate toDate);

    interface Payables {
        BigDecimal getTotal();
        BigDecimal getPending();
        long getDocuments();
        BigDecimal getOverdue();
        BigDecimal getDue7();
        BigDecimal getDue15();
        BigDecimal getDue30();
        BigDecimal getUndated();
    }

    @Query(value = """
            select sum(balance) as total, sum(balance) filter(where status='PENDIENTE') as pending,
                   count(*) as documents, sum(balance) filter(where due_date < :today) as overdue,
                   sum(balance) filter(where due_date between :today and cast(:today as date)+7) as due7,
                   sum(balance) filter(where due_date between :today and cast(:today as date)+15) as due15,
                   sum(balance) filter(where due_date between :today and cast(:today as date)+30) as due30,
                   sum(balance) filter(where due_date is null) as undated
            from compra where empresa_id=:companyId and status in ('PENDIENTE','PARCIAL') and balance>0
            """, nativeQuery = true)
    Payables payables(Long companyId, LocalDate today);

    @Query("""
            select p.supplier.id, coalesce(sum(p.balance), 0)
            from Purchase p
            where p.company.id = :companyId
              and p.balance > 0
              and p.status <> 'ANULADA'
            group by p.supplier.id
            """)
    List<Object[]> sumPayableBalanceGroupedBySupplier(Long companyId);


    long countByCompanyIdAndBalanceGreaterThan(Long companyId, java.math.BigDecimal amount);


    long countByCompanyIdAndCreatedAtBetween(Long companyId, LocalDateTime from, LocalDateTime to);

    boolean existsByCompanyIdAndSupplierIdAndInvoiceNumberIgnoreCase(Long companyId, Long supplierId, String invoiceNumber);

    boolean existsByCompanyIdAndSupplierIdAndInvoiceNumberIgnoreCaseAndIdNot(Long companyId, Long supplierId, String invoiceNumber, Long id);
}
