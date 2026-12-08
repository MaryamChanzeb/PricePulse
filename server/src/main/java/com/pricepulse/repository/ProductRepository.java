package com.pricepulse.repository;

import com.pricepulse.model.Product;
import com.pricepulse.model.Store;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ProductRepository extends JpaRepository<Product, Long> {

    /** Has this store's SKU been seen before? If not, the product is created (FR-14). */
    Optional<Product> findByStoreAndStoreSku(Store store, String storeSku);

    long countByStore(Store store);

    /** A product card links to a product page: is a product with that page address known in this store? */
    Optional<Product> findFirstByStoreAndUrlOrderByIdAsc(Store store, String url);

    /** Candidates for the cross-store comparison: products whose title contains a word (parameterised query). */
    List<Product> findTop100ByTitleContainingIgnoreCase(String word);

    /** Product search without words: the newest products. */
    List<Product> findTop200ByOrderByIdDesc();

    /** Product search by a pasted page address (without "?query" or "#part"). */
    List<Product> findTop20ByUrlStartingWith(String url);

    /**
     * Automatic tracker: products of enabled stores that someone watches or that a shopper saw recently,
     * and that the tracker has not tried since trackedBefore. Never tried first, then the longest-waiting.
     */
    @Query("""
            select p.id from Product p
            where p.store.supported = true
              and (p.lastTrackedAt is null or p.lastTrackedAt < :trackedBefore)
              and (exists (select w.id from WatchItem w where w.product = p)
                   or exists (select o.id from PriceObservation o where o.product = p and o.observedAt > :seenAfter))
            order by p.lastTrackedAt asc nulls first, p.id asc
            """)
    List<Long> findIdsToTrack(@Param("seenAfter") Instant seenAfter, @Param("trackedBefore") Instant trackedBefore,
                              Pageable page);
}
