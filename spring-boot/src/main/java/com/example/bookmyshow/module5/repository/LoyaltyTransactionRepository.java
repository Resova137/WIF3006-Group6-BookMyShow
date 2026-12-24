package com.example.bookmyshow.module5.repository;

import com.example.bookmyshow.module4.enums.BookingStatus;
import com.example.bookmyshow.module5.model.LoyaltyTransaction;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;

@Repository
public interface LoyaltyTransactionRepository extends JpaRepository<LoyaltyTransaction, Long> {

    boolean existsByReference(String reference);

    List<LoyaltyTransaction> findByUserIdOrderByCreatedAtDescIdDesc(Integer userId);

    /**
     * References of a user's Module 4 bookings with the given status and total that have no ledger entry yet,
     * newest first. Read-only access to Module 4's table: only the reference column is selected, so the
     * booking QR image LOBs are never loaded, and the filter runs in the database rather than in memory.
     */
    @Query("""
            select o.bookingReference from BookingOrder o
            where o.userId = :userId
              and o.status = :status
              and o.totalPaid = :amount
              and not exists (select t.id from LoyaltyTransaction t where t.reference = o.bookingReference)
            order by o.createdAt desc, o.id desc
            """)
    List<String> findUnaccruedBookingReferences(@Param("userId") Integer userId,
                                                @Param("status") BookingStatus status,
                                                @Param("amount") BigDecimal amount,
                                                Pageable pageable);
}
