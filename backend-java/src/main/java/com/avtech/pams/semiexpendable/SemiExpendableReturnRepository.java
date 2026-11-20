package com.avtech.pams.semiexpendable;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SemiExpendableReturnRepository extends JpaRepository<SemiExpendableReturn, Long> {

    List<SemiExpendableReturn> findByIssueIdOrderByIdDesc(Long issueId);

    List<SemiExpendableReturn> findByPropertyIdOrderByIdDesc(Long propertyId);
}
