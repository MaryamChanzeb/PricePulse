package com.pricepulse.service;

import com.pricepulse.TestUsers;
import com.pricepulse.dto.AdminSummaryResponse;
import com.pricepulse.dto.FlaggedObservationResponse;
import com.pricepulse.dto.VerdictResponse;
import com.pricepulse.exception.DuplicateStoreException;
import com.pricepulse.exception.ProductNotFoundException;
import com.pricepulse.exception.RoleAccessDeniedException;
import com.pricepulse.exception.ValidationException;
import com.pricepulse.model.Admin;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.PriceObservation;
import com.pricepulse.model.Product;
import com.pricepulse.model.Shopper;
import com.pricepulse.model.Store;
import com.pricepulse.model.Verdict;
import com.pricepulse.repository.DiscountVerdictRepository;
import com.pricepulse.repository.PriceObservationRepository;
import com.pricepulse.repository.ProductRepository;
import com.pricepulse.repository.StoreRepository;
import com.pricepulse.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** FR-36 to FR-39 with mocked repositories. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AdminServiceTest {

    @Mock private UserRepository userRepository;
    @Mock private StoreRepository storeRepository;
    @Mock private ProductRepository productRepository;
    @Mock private PriceObservationRepository observationRepository;
    @Mock private DiscountVerdictRepository verdictRepository;
    @Mock private ScheduledPriceTrackerService trackerService;
    @Mock private ArchiveLookupService archiveLookupService;
    @Mock private StoreDiscoveryService storeDiscoveryService;
    @Mock private AutomaticObservationService automaticObservationService;

    private AdminService service;
    private Admin admin;
    private Shopper sara;
    private Store daraz;
    private Product watch;

    @BeforeEach
    void setUp() {
        service = new AdminService(userRepository, storeRepository, productRepository, observationRepository, verdictRepository,
                trackerService, archiveLookupService, storeDiscoveryService, automaticObservationService);
        admin = TestUsers.admin(9L, "admin@pp.pk");
        sara = TestUsers.shopper(1L, "sara@mail.pk");
        daraz = new Store("Daraz", "daraz.pk", "PKR", true);
        ReflectionTestUtils.setField(daraz, "id", 1L);
        watch = new Product(daraz, "123", "Smart Watch X2", "https://www.daraz.pk/products/w-i123.html", null);
        when(userRepository.findById(9L)).thenReturn(Optional.of(admin));
        when(userRepository.findById(1L)).thenReturn(Optional.of(sara));
    }

    private PriceObservation flaggedPrice(String price) {
        PriceObservation observation = new PriceObservation(watch, sara, new BigDecimal(price), null, false, Instant.now());
        observation.markFlagged();
        return observation;
    }

    @Test
    void shopperIsRefusedEvenIfTheUrlRuleWasMissing() {
        // Second line of defence: Shopper.canReviewObservations() answers false
        assertThatThrownBy(() -> service.flagged(1L))
                .isInstanceOf(RoleAccessDeniedException.class).hasMessage("Access denied for your role");
        assertThatThrownBy(() -> service.decide(1L, 5L, "APPROVE")).isInstanceOf(RoleAccessDeniedException.class);
    }

    @Test
    void flaggedListShowsSubmitterPriceAndLastKnownPrice() {
        when(observationRepository.findByStatusOrderByObservedAtAsc(ObservationStatus.FLAGGED)).thenReturn(List.of(flaggedPrice("599")));
        PriceObservation lastAccepted = new PriceObservation(watch, sara, new BigDecimal("5999"), null, false, Instant.now());
        when(observationRepository.findFirstByProductAndStatusOrderByObservedAtDesc(watch, ObservationStatus.ACCEPTED))
                .thenReturn(Optional.of(lastAccepted));

        FlaggedObservationResponse row = service.flagged(9L).get(0);

        assertThat(row.productTitle()).isEqualTo("Smart Watch X2");
        assertThat(row.submittedBy()).isEqualTo("sara@mail.pk");
        assertThat(row.price()).isEqualByComparingTo("599");
        assertThat(row.lastKnownPrice()).isEqualByComparingTo("5999");
    }

    @Test
    void approveAndRejectChangeTheStatus() {
        PriceObservation first = flaggedPrice("599");
        PriceObservation second = flaggedPrice("95000");
        when(observationRepository.findById(5L)).thenReturn(Optional.of(first));
        when(observationRepository.findById(6L)).thenReturn(Optional.of(second));

        assertThat(service.decide(9L, 5L, "approve")).isEqualTo(ObservationStatus.ACCEPTED);
        assertThat(service.decide(9L, 6L, "REJECT")).isEqualTo(ObservationStatus.REJECTED);
    }

    @Test
    void onlyFlaggedPricesCanBeDecidedAndDecisionMustBeKnown() {
        PriceObservation accepted = new PriceObservation(watch, sara, new BigDecimal("5999"), null, false, Instant.now());
        when(observationRepository.findById(5L)).thenReturn(Optional.of(accepted));
        when(observationRepository.findById(6L)).thenReturn(Optional.of(flaggedPrice("599")));
        when(observationRepository.findById(7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.decide(9L, 5L, "APPROVE"))
                .isInstanceOf(ValidationException.class).hasMessage("Only flagged prices can be approved or rejected");
        assertThatThrownBy(() -> service.decide(9L, 6L, "MAYBE"))
                .isInstanceOf(ValidationException.class).hasMessage("Decision must be APPROVE or REJECT");
        assertThatThrownBy(() -> service.decide(9L, 7L, "APPROVE"))
                .isInstanceOf(ProductNotFoundException.class).hasMessage("Observation not found");
    }

    @Test
    void addStoreCleansTheDomainAndRefusesDuplicates() {
        when(storeRepository.save(any(Store.class))).thenAnswer(call -> call.getArgument(0));
        when(storeRepository.existsByDomain("example.pk")).thenReturn(false);

        assertThat(service.addStore(9L, "Example", "https://www.Example.pk/shop", null).domain()).isEqualTo("example.pk");

        when(storeRepository.existsByDomain("daraz.pk")).thenReturn(true);
        assertThatThrownBy(() -> service.addStore(9L, "Daraz again", "daraz.pk", "PKR"))
                .isInstanceOf(DuplicateStoreException.class);
        assertThatThrownBy(() -> service.addStore(9L, "Bad", "not a domain", "PKR"))
                .isInstanceOf(ValidationException.class).hasMessage("Enter a domain such as daraz.pk");
    }

    @Test
    void disableAndEnableAStore() {
        when(storeRepository.findById(1L)).thenReturn(Optional.of(daraz));

        assertThat(service.setSupported(9L, 1L, false).supported()).isFalse();
        assertThat(daraz.isSupported()).isFalse();
        assertThat(service.setSupported(9L, 1L, true).supported()).isTrue();
        verify(storeRepository, never()).save(any());
    }

    @Test
    void onlyAnAdminCanReanalyseAndAProductWithoutAcceptedPricesGetsAClearAnswer() {
        VerdictResponse genuine = new VerdictResponse(5L, Verdict.GENUINE, "test", null, null, null, null, null, null);
        when(automaticObservationService.reanalyse(5L)).thenReturn(Optional.of(genuine));
        when(automaticObservationService.reanalyse(6L)).thenReturn(Optional.empty());

        assertThat(service.reanalyse(9L, 5L).verdict()).isEqualTo(Verdict.GENUINE);
        assertThatThrownBy(() -> service.reanalyse(9L, 6L)).isInstanceOf(ValidationException.class)
                .hasMessageContaining("no accepted price");
        assertThatThrownBy(() -> service.reanalyse(1L, 5L)).isInstanceOf(RoleAccessDeniedException.class);
    }

    @Test
    void summaryCountsObservationsAndEveryVerdictPerStore() {
        when(storeRepository.findAllByOrderByNameAsc()).thenReturn(List.of(daraz));
        when(observationRepository.countObservationsPerStore()).thenReturn(List.<Object[]>of(new Object[]{1L, 12L}));
        when(verdictRepository.countVerdictsPerStore()).thenReturn(List.<Object[]>of(
                new Object[]{1L, Verdict.GENUINE, 3L}, new Object[]{1L, Verdict.INFLATED_ORIGINAL, 2L}));
        when(userRepository.countShoppers()).thenReturn(4L);
        when(observationRepository.countByStatus(ObservationStatus.FLAGGED)).thenReturn(1L);

        AdminSummaryResponse summary = service.summary(9L);

        assertThat(summary.shoppers()).isEqualTo(4L);
        assertThat(summary.flaggedWaiting()).isEqualTo(1L);
        AdminSummaryResponse.StoreSummary store = summary.stores().get(0);
        assertThat(store.observations()).isEqualTo(12L);
        assertThat(store.verdicts().get(Verdict.GENUINE)).isEqualTo(3L);
        assertThat(store.verdicts().get(Verdict.INFLATED_ORIGINAL)).isEqualTo(2L);
        assertThat(store.verdicts().get(Verdict.PERPETUAL_SALE)).isZero();
    }
}
