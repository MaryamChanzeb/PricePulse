package com.pricepulse.service;

import com.pricepulse.dto.AdminSummaryResponse;
import com.pricepulse.dto.ArchiveLookupResponse;
import com.pricepulse.dto.DiscoveryResponse;
import com.pricepulse.dto.FlaggedObservationResponse;
import com.pricepulse.dto.StoreResponse;
import com.pricepulse.dto.TrackerRunResponse;
import com.pricepulse.dto.VerdictResponse;
import com.pricepulse.exception.DuplicateStoreException;
import com.pricepulse.exception.NotLoggedInException;
import com.pricepulse.exception.ProductNotFoundException;
import com.pricepulse.exception.RoleAccessDeniedException;
import com.pricepulse.exception.ValidationException;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.PriceObservation;
import com.pricepulse.model.Store;
import com.pricepulse.model.User;
import com.pricepulse.model.Verdict;
import com.pricepulse.repository.DiscountVerdictRepository;
import com.pricepulse.repository.PriceObservationRepository;
import com.pricepulse.repository.ProductRepository;
import com.pricepulse.repository.StoreRepository;
import com.pricepulse.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Admin functions (FR-36 to FR-39, UC6, UC7).
 * SecurityConfig already allows /api/admin/** only for ADMIN. As a second check every method asks
 * user.canReviewObservations() - Shopper answers false, Admin answers true (polymorphism, SDS 3.1).
 */
@Service
public class AdminService {

    private static final Pattern DOMAIN = Pattern.compile("^([a-z0-9-]+(\\.[a-z0-9-]+)+|localhost)(:\\d{1,5})?$");
    private static final Pattern CURRENCY = Pattern.compile("^[A-Za-z]{3}$");

    private final UserRepository userRepository;
    private final StoreRepository storeRepository;
    private final ProductRepository productRepository;
    private final PriceObservationRepository observationRepository;
    private final DiscountVerdictRepository verdictRepository;
    private final ScheduledPriceTrackerService trackerService;
    private final ArchiveLookupService archiveLookupService;
    private final StoreDiscoveryService storeDiscoveryService;
    private final AutomaticObservationService automaticObservationService;

    public AdminService(UserRepository userRepository, StoreRepository storeRepository, ProductRepository productRepository,
                        PriceObservationRepository observationRepository, DiscountVerdictRepository verdictRepository,
                        ScheduledPriceTrackerService trackerService, ArchiveLookupService archiveLookupService,
                        StoreDiscoveryService storeDiscoveryService, AutomaticObservationService automaticObservationService) {
        this.automaticObservationService = automaticObservationService;
        this.userRepository = userRepository;
        this.storeRepository = storeRepository;
        this.productRepository = productRepository;
        this.observationRepository = observationRepository;
        this.verdictRepository = verdictRepository;
        this.trackerService = trackerService;
        this.archiveLookupService = archiveLookupService;
        this.storeDiscoveryService = storeDiscoveryService;
    }

    // ---------- flagged prices (FR-36, FR-37) ----------

    /** FR-36: flagged prices with product, submitting user, submitted price and last known price. Oldest first. */
    @Transactional(readOnly = true)
    public List<FlaggedObservationResponse> flagged(Long adminId) {
        requireReviewer(adminId);
        List<FlaggedObservationResponse> result = new ArrayList<>();
        for (PriceObservation observation : observationRepository.findByStatusOrderByObservedAtAsc(ObservationStatus.FLAGGED)) {
            BigDecimal lastKnown = observationRepository
                    .findFirstByProductAndStatusOrderByObservedAtDesc(observation.getProduct(), ObservationStatus.ACCEPTED)
                    .map(PriceObservation::getPrice)
                    .orElse(null);
            result.add(new FlaggedObservationResponse(observation.getId(), observation.getProduct().getId(),
                    observation.getProduct().getTitle(), observation.getProduct().getStore().getName(),
                    submittedBy(observation), observation.getPrice(), lastKnown, observation.getObservedAt()));
        }
        return result;
    }

    /** The shopper's email, or who collected a price the server found itself. */
    static String submittedBy(PriceObservation observation) {
        return switch (observation.getSource()) {
            case SHOPPER -> observation.getUser().getEmail();
            case TRACKER -> "Price Pulse tracker";
            case ARCHIVE -> "Internet Archive copy";
        };
    }

    /**
     * FR-37: APPROVE makes a flagged price count in analysis from now on; REJECT excludes it permanently.
     * @return the new status
     */
    @Transactional
    public ObservationStatus decide(Long adminId, Long observationId, String decision) {
        requireReviewer(adminId);
        PriceObservation observation = observationRepository.findById(observationId)
                .orElseThrow(() -> new ProductNotFoundException("Observation not found"));
        if (observation.getStatus() != ObservationStatus.FLAGGED) {
            throw new ValidationException("Only flagged prices can be approved or rejected");
        }
        String choice = decision == null ? "" : decision.trim().toUpperCase(Locale.ROOT);
        switch (choice) {
            case "APPROVE" -> observation.approve();
            case "REJECT" -> observation.reject();
            default -> throw new ValidationException("Decision must be APPROVE or REJECT");
        }
        return observation.getStatus();
    }

    // ---------- stores (FR-38) ----------

    @Transactional(readOnly = true)
    public List<StoreResponse> stores(Long adminId) {
        requireReviewer(adminId);
        List<StoreResponse> result = new ArrayList<>();
        for (Store store : storeRepository.findAllByOrderByNameAsc()) {
            result.add(StoreResponse.from(store, productRepository.countByStore(store)));
        }
        return result;
    }

    /** UC7: add a store by name and domain. New stores start enabled. */
    @Transactional
    public StoreResponse addStore(Long adminId, String name, String domain, String currency) {
        requireReviewer(adminId);
        if (name == null || name.isBlank()) {
            throw new ValidationException("Store name is required");
        }
        String cleanDomain = normaliseDomain(domain);
        String cleanCurrency = (currency == null || currency.isBlank()) ? "PKR" : currency.trim();
        if (!CURRENCY.matcher(cleanCurrency).matches()) {
            throw new ValidationException("Currency must be a 3-letter code such as PKR");
        }
        if (storeRepository.existsByDomain(cleanDomain)) {
            throw new DuplicateStoreException();
        }
        Store saved = storeRepository.save(new Store(name.trim(), cleanDomain, cleanCurrency, true));
        return StoreResponse.from(saved, 0);
    }

    /** FR-38: enable or disable. A disabled store's prices are refused with 422 (FR-11). */
    @Transactional
    public StoreResponse setSupported(Long adminId, Long storeId, boolean supported) {
        requireReviewer(adminId);
        Store store = storeRepository.findById(storeId).orElseThrow(() -> new ProductNotFoundException("Store not found"));
        if (supported) {
            store.enable();
        } else {
            store.disable();
        }
        return StoreResponse.from(store, productRepository.countByStore(store));
    }

    /** "https://www.Example.pk/shop" -> "example.pk". Throws when it does not look like a domain. */
    static String normaliseDomain(String input) {
        if (input == null || input.isBlank()) {
            throw new ValidationException("Domain is required");
        }
        String domain = input.trim().toLowerCase(Locale.ROOT).replaceFirst("^https?://", "");
        int slash = domain.indexOf('/');
        if (slash >= 0) {
            domain = domain.substring(0, slash);
        }
        if (domain.startsWith("www.")) {
            domain = domain.substring(4);
        }
        if (!DOMAIN.matcher(domain).matches()) {
            throw new ValidationException("Enter a domain such as daraz.pk");
        }
        return domain;
    }

    // ---------- summary (FR-39) ----------

    @Transactional(readOnly = true)
    public AdminSummaryResponse summary(Long adminId) {
        requireReviewer(adminId);

        Map<Long, Long> observationsByStore = new HashMap<>();
        for (Object[] row : observationRepository.countObservationsPerStore()) {
            observationsByStore.put((Long) row[0], (Long) row[1]);
        }
        Map<Long, Map<Verdict, Long>> verdictsByStore = new HashMap<>();
        for (Object[] row : verdictRepository.countVerdictsPerStore()) {
            verdictsByStore.computeIfAbsent((Long) row[0], id -> new EnumMap<>(Verdict.class))
                    .put((Verdict) row[1], (Long) row[2]);
        }

        List<AdminSummaryResponse.StoreSummary> stores = new ArrayList<>();
        for (Store store : storeRepository.findAllByOrderByNameAsc()) {
            Map<Verdict, Long> verdicts = new EnumMap<>(Verdict.class);
            for (Verdict verdict : Verdict.values()) {
                verdicts.put(verdict, 0L); // every verdict appears, also when its count is 0
            }
            verdicts.putAll(verdictsByStore.getOrDefault(store.getId(), Map.of()));
            stores.add(new AdminSummaryResponse.StoreSummary(store.getId(), store.getName(), store.getDomain(),
                    store.isSupported(), productRepository.countByStore(store),
                    observationsByStore.getOrDefault(store.getId(), 0L), verdicts));
        }
        return new AdminSummaryResponse(userRepository.countShoppers(),
                observationRepository.countByStatus(ObservationStatus.FLAGGED), stores);
    }

    // ---------- automatic tracker (no transaction here: these read other websites, which can take a while) ----------

    public TrackerRunResponse runTracker(Long adminId) {
        requireReviewer(adminId);
        return trackerService.runNow();
    }

    public ArchiveLookupResponse archiveLookup(Long adminId, Long productId) {
        requireReviewer(adminId);
        return archiveLookupService.lookup(productId, true);
    }

    public DiscoveryResponse discover(Long adminId, Long storeId) {
        requireReviewer(adminId);
        return storeDiscoveryService.discover(storeId, null);
    }

    /** Works out a product's verdict again from its current history (see AutomaticObservationService.reanalyse). */
    public VerdictResponse reanalyse(Long adminId, Long productId) {
        requireReviewer(adminId);
        return automaticObservationService.reanalyse(productId)
                .orElseThrow(() -> new ValidationException("This product has no accepted price yet"));
    }

    private User requireReviewer(Long adminId) {
        User user = userRepository.findById(adminId).orElseThrow(NotLoggedInException::new);
        if (!user.canReviewObservations()) {
            throw new RoleAccessDeniedException();
        }
        return user;
    }
}
