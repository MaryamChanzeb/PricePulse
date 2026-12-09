package com.pricepulse.repository;

import com.pricepulse.model.DiscountVerdict;
import com.pricepulse.model.PriceObservation;
import com.pricepulse.model.Product;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface DiscountVerdictRepository extends JpaRepository<DiscountVerdict, Long> {

    /** The latest verdict of a product (GET /api/products/{id}/verdict, dashboard cards). */
    Optional<DiscountVerdict> findFirstByProductOrderByCreatedAtDesc(Product product);

    /** The verdict produced by one observation (FR-23). */
    Optional<DiscountVerdict> findByObservation(PriceObservation observation);

    /** FR-39: rows of [store id, verdict, number of verdicts]. */
    @Query("select p.store.id, v.verdict, count(v) from DiscountVerdict v join v.product p group by p.store.id, v.verdict")
    List<Object[]> countVerdictsPerStore();

    /** Sample Store reset only. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from DiscountVerdict v where v.product.id in (select p.id from Product p where p.store.id = :storeId)")
    void deleteOfStore(@Param("storeId") Long storeId);

    /** Products whose latest verdict is a real one about a claimed discount, made after the given time (sale digest). */
    @Query("""
            select v from DiscountVerdict v join fetch v.product join fetch v.observation
            where v.createdAt > :after and v.claimedDiscountPct is not null
              and v.verdict <> com.pricepulse.model.Verdict.NOT_ENOUGH_DATA
              and v.createdAt = (select max(v2.createdAt) from DiscountVerdict v2 where v2.product = v.product)
            """)
    List<DiscountVerdict> findLatestSaleVerdictsSince(@Param("after") Instant after);

    /** Product search: the latest verdict of each of the given products (one query). */
    @Query("""
            select v from DiscountVerdict v
            where v.product.id in :ids
              and v.createdAt = (select max(v2.createdAt) from DiscountVerdict v2 where v2.product = v.product)
            """)
    List<DiscountVerdict> findLatestForProducts(@Param("ids") Collection<Long> ids);
}
