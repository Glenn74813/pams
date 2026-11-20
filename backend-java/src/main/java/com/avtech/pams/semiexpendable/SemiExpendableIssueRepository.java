package com.avtech.pams.semiexpendable;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface SemiExpendableIssueRepository extends JpaRepository<SemiExpendableIssue, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from SemiExpendableIssue s where s.id = :id")
    Optional<SemiExpendableIssue> lockById(@Param("id") Long id);

    @Query("""
            select s from SemiExpendableIssue s
            where (:status is null or s.status = :status)
              and (:outstanding = false or (s.quantityReturned < s.quantity and s.status <> 'expired'))
              and (:itemId is null or s.itemId = :itemId)
              and (:holderId is null or s.issuedTo = :holderId)
              and (:search is null
                   or lower(coalesce(s.custodianName, '')) like lower(concat('%', cast(:search as string), '%'))
                   or lower(coalesce(s.icsNumber, '')) like lower(concat('%', cast(:search as string), '%')))
            order by s.issuedDate desc, s.id desc
            """)
    Page<SemiExpendableIssue> search(@Param("status") String status, @Param("outstanding") boolean outstanding,
                                     @Param("itemId") Long itemId, @Param("holderId") Long holderId,
                                     @Param("search") String search, Pageable pageable);

    /** Holdings of an item a person still has, to stop a second issue before the first ends (Circular 2022-004 §4.10). */
    @Query("select s from SemiExpendableIssue s where s.itemId = :itemId and s.issuedTo = :holder and s.status in ('issued', 'partially_returned')")
    List<SemiExpendableIssue> held(@Param("itemId") Long itemId, @Param("holder") Long holder);

    /** Low-valued lines whose useful life has ended. */
    @Query("select s from SemiExpendableIssue s where s.expiresOn <= :today and s.status in ('issued', 'partially_returned')")
    List<SemiExpendableIssue> lapsing(@Param("today") LocalDate today);

    /** Lines whose ICS is due for renewal by the given date. */
    @Query("select s from SemiExpendableIssue s where s.renewBy <= :by and s.status in ('issued', 'partially_returned') order by s.renewBy, s.id")
    List<SemiExpendableIssue> dueForRenewal(@Param("by") LocalDate by);
}
