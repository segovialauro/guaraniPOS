package com.guarani.pos.cash.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.guarani.pos.cash.model.CashSession;

public interface CashSessionRepository extends JpaRepository<CashSession, Long> {

    Optional<CashSession> findFirstByCompany_IdAndEstadoOrderByOpenedAtDesc(Long companyId, String estado);//borrar mas adelante

    @org.springframework.data.jpa.repository.Query("""
        select c from CashSession c where c.company.id = :companyId
          and (:status is null or c.estado = :status)
          and (cast(:startAt as timestamp) is null or c.openedAt >= :startAt)
          and (cast(:endAt as timestamp) is null or c.openedAt < :endAt)
        order by c.openedAt desc
        """)
    List<CashSession> history(Long companyId, String status, LocalDateTime startAt, LocalDateTime endAt);
    
    Optional<CashSession> findFirstByCompany_IdAndUser_IdAndEstadoOrderByOpenedAtDesc(//elde arriba que se borra por este
            Long companyId,
            Long userId,
            String estado
    );

    Optional<CashSession> findByIdAndCompany_Id(Long id, Long companyId);
    
    long countByCompany_IdAndEstado(Long companyId, String estado);
}
