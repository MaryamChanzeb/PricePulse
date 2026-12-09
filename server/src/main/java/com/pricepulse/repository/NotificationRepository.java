package com.pricepulse.repository;

import com.pricepulse.model.Notification;
import com.pricepulse.model.Product;
import com.pricepulse.model.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    /** Number on the extension icon (FR-31). Uses the (user_id, is_read) index. */
    long countByUserAndReadFalse(User user);

    List<Notification> findByUserOrderByCreatedAtDesc(User user);

    /** "Mark all as read" on the dashboard. */
    List<Notification> findByUserAndReadFalse(User user);

    /** A notification only its owner may mark as read (FR-32). */
    Optional<Notification> findByIdAndUser(Long id, User user);

    /** Sample Store reset only. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from Notification n where n.product.id in (select p.id from Product p where p.store.id = :storeId)")
    void deleteOfStore(@Param("storeId") Long storeId);

    /** Did this user get a notification that starts with these words after the given time? (one sale digest a day) */
    boolean existsByUserAndMessageStartingWithAndCreatedAtAfter(User user, String start, Instant after);

    /** The newest verdict notification of a user about a product (no repeated verdict e-mails). */
    Optional<Notification> findFirstByUserAndProductAndMessageContainingOrderByCreatedAtDesc(User user, Product product,
                                                                                         String words);
}
