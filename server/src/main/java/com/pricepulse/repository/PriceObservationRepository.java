package com.pricepulse.repository;

import com.pricepulse.model.ObservationSource;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.PriceObservation;
import com.pricepulse.model.Product;
import com.pricepulse.model.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface PriceObservationRepository extends JpaRepository<PriceObservation, Long> {

    /** "History" for the rules: accepted observations of a product, newest first (SDS 4.1). */
    List<PriceObservation> findByProductAndStatusOrderByObservedAtDesc(Product product, ObservationStatus status);

    /** Price history chart for the last 30 or 90 days, oldest first (FR-34). */
    List<PriceObservation> findByProductAndStatusAndObservedAtAfterOrderByObservedAtAsc(
            Product product, ObservationStatus status, Instant after);

    /** The last accepted price, used for the outlier check (FR-13). */
    Optional<PriceObservation> findFirstByProductAndStatusOrderByObservedAtDesc(Product product, ObservationStatus status);

    /** Same user + same product inside the duplicate window? (FR-12) */
    Optional<PriceObservation> findFirstByProductAndUserAndObservedAtAfterOrderByObservedAtDesc(
            Product product, User user, Instant after);

    /** Admin review list (FR-36), oldest first. */
    List<PriceObservation> findByStatusOrderByObservedAtAsc(ObservationStatus status);

    long countByProductAndStatus(Product product, ObservationStatus status);

    /** Tracker: did the server already record this product recently? (its own duplicate window) */
    boolean existsByProductAndSourceAndObservedAtAfter(Product product, ObservationSource source, Instant after);

    /** Archive lookup: is the price of this archived copy already in the history? */
    boolean existsByProductAndObservedAt(Product product, Instant observedAt);

    /** Flagged prices waiting for the admin. */
    long countByStatus(ObservationStatus status);

    /** FR-39: rows of [store id, number of observations]. */
    @Query("select p.store.id, count(o) from PriceObservation o join o.product p group by p.store.id")
    List<Object[]> countObservationsPerStore();

    /** Product search: the newest observation with this status of each of the given products (one query). */
    @Query("""
            select o from PriceObservation o
            where o.product.id in :ids and o.status = :status
              and o.observedAt = (select max(o2.observedAt) from PriceObservation o2
                                  where o2.product = o.product and o2.status = :status)
            """)
    List<PriceObservation> findLatestForProducts(@Param("ids") Collection<Long> ids,
                                                 @Param("status") ObservationStatus status);

    /** Admin "Extension users": prices each user sent from the extension, and when they last sent one. */
    @Query("select o.user.id, count(o), max(o.observedAt) from PriceObservation o where o.user is not null group by o.user.id")
    List<Object[]> activityPerUser();

    /** The Sample Store's own newest price (no shopper). */
    Optional<PriceObservation> findFirstByProductAndUserIsNullAndStatusOrderByObservedAtDesc(Product product,
                                                                                            ObservationStatus status);

    /** Sample Store reset only. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from PriceObservation o where o.product.id in (select p.id from Product p where p.store.id = :storeId)")
    void deleteOfStore(@Param("storeId") Long storeId);

    /** Rows of [product id, user id, last time that user's extension saw it], without users who watch the product. */
    @Query("""
            select o.product.id, o.user.id, max(o.observedAt) from PriceObservation o
            where o.product.id in :ids and o.user is not null and o.observedAt > :after
              and not exists (select w.id from WatchItem w where w.user = o.user and w.product = o.product)
            group by o.product.id, o.user.id
            """)
    List<Object[]> lastSeenByNonWatchers(@Param("ids") Collection<Long> ids, @Param("after") Instant after);

    /** Admin overview: users who sent at least one price since the given time. */
    @Query("select count(distinct o.user.id) from PriceObservation o where o.user is not null and o.observedAt > :after")
    long countActiveUsersSince(@Param("after") Instant after);
}
