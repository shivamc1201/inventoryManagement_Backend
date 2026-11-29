package com.nector.userservice.dispatch.repository;

import com.nector.userservice.dispatch.entity.Gdn;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;


@Repository
public interface GdnRepository extends JpaRepository<Gdn, Long> {

    Optional<Gdn> findByOrderId(Long orderId);

    boolean existsByOrderId(Long orderId);

    @Query("SELECT DISTINCT g FROM Gdn g LEFT JOIN FETCH g.gdnItems")
    List<Gdn> findAllWithItems();

    // A GDN has no distributor of its own; it belongs to the distributor of its cart (orderId)
    @Query("SELECT g FROM Gdn g WHERE g.orderId IN (SELECT c.id FROM Cart c WHERE c.distributorId = :distributorId) " +
           "AND g.gdnDate BETWEEN :from AND :to ORDER BY g.gdnDate DESC")
    List<Gdn> findForDistributor(@Param("distributorId") Long distributorId,
                                 @Param("from") LocalDateTime from,
                                 @Param("to") LocalDateTime to);

    // --- Report queries ---

    @Query("SELECT g FROM Gdn g WHERE g.gdnDate BETWEEN :from AND :to " +
           "AND (:status IS NULL OR g.deliveryStatus = :status) ORDER BY g.gdnDate DESC")
    Page<Gdn> findByGdnDateBetween(@Param("from") LocalDateTime from,
                                    @Param("to") LocalDateTime to,
                                    @Param("status") com.nector.userservice.dispatch.entity.Gdn.DeliveryStatus status,
                                    Pageable pageable);

    @Query("SELECT g FROM Gdn g WHERE g.gdnDate BETWEEN :from AND :to ORDER BY g.gdnDate DESC")
    List<Gdn> findAllByGdnDateBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("SELECT COUNT(g), COALESCE(SUM(g.totalWeight), 0), COALESCE(SUM(g.totalPackages), 0) " +
           "FROM Gdn g WHERE g.gdnDate BETWEEN :from AND :to")
    List<Object[]> getDispatchSummary(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    Page<Gdn> findByDeliveryStatusOrderByGdnDateAsc(Gdn.DeliveryStatus status, Pageable pageable);
}