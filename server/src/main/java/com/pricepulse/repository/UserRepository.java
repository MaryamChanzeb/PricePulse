package com.pricepulse.repository;

import com.pricepulse.model.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

/**
 * Database access for users. Spring Data writes the SQL from the method names, always as
 * parameterised queries (NFR-02), so user input can never change the SQL itself.
 */
public interface UserRepository extends JpaRepository<User, Long> {

    /** Login (FR-04). Returns a Shopper or an Admin object depending on the role column. */
    Optional<User> findByEmail(String email);

    /** Sign-up check for FR-02. */
    boolean existsByEmail(String email);

    /** Admin summary: number of shopper accounts. Shopper is the subclass entity, so JPQL counts only those rows. */
    @Query("select count(s) from Shopper s")
    long countShoppers();

    /** Admin "Extension users": every shopper account, newest first. */
    @Query("select s from Shopper s order by s.createdAt desc")
    List<User> findShoppersNewestFirst();
}
