package com.guarani.pos.company.repository;

import com.guarani.pos.company.model.Company;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface CompanyRepository extends JpaRepository<Company, Long> {
    // Acquire before reading stock, document numbers or open shifts, until commit.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Company c where c.id = :companyId")
    Company lockForOperations(Long companyId);

    Optional<Company> findByCodeIgnoreCase(String code);

    java.util.List<Company> findAllByOrderByNameAsc();
}
