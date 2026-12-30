package com.guarani.pos.budget.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.guarani.pos.budget.model.Budget;

public interface BudgetRepository extends JpaRepository<Budget, Long> {

    @Query("""
        select distinct b from Budget b join fetch b.createdBy left join fetch b.customer
        left join fetch b.details d join fetch d.product
        where b.company.id = :companyId and b.estado = 'EN_CAJA'
        and (:sellerId is null or b.createdBy.id = :sellerId)
        order by b.sentAt, b.id
        """)
    List<Budget> checkoutQueue(Long companyId, Long sellerId);

    List<Budget> findTop20ByCompanyIdOrderByFechaDesc(Long companyId);
    List<Budget> findTop20ByCompanyIdAndCreatedByIdOrderByFechaDesc(Long companyId, Long userId);

    long countByCompanyId(Long companyId);

    @Query("""
        select count(b)
        from Budget b
        where b.company.id = :companyId
          and b.estado = 'PENDIENTE'
    """)
    long countPending(Long companyId);
    
    Optional<Budget> findByIdAndCompanyId(Long id, Long companyId);
}
