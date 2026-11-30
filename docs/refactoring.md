# Refactoring example: POST /api/observations

Course requirement: one refactoring with before and after code. Slice Z8, 29 Nov 2026.
BEFORE code: `docs/refactoring-before.md` (also in Git history before this change).
AFTER code: `server/src/main/java/com/pricepulse/service/ObservationService.java` and `controller/ObservationController.java`.

## What was wrong (before)

| Problem | Before |
|---------|--------|
| Layer violation (SDS 2.1) | `ObservationController` used 5 repositories directly |
| Long method | `submit()` was one method of about 100 lines with 10 numbered steps |
| Too many dependencies | The controller's constructor took 8 objects |
| Rules in the web layer | Price check, duplicate window, outlier rule, product creation, verdict and alerts all in the controller |
| Not testable alone | The outlier rule or the domain parsing could only be tested by running the whole request |
| Transaction in the web layer | `@Transactional` on a controller method |

## Refactorings applied

1. **Extract Class / Move Method** - the whole body of `submit()` moved to a new service, `ObservationService.record()`.
2. **Extract Method** - the long method was split into small methods named after what they do, matching SDS Figure 5:
   `validate()`, `parsePrice()`, `findSupportedStore()`, `domainOf()`, `findOrCreateProduct()`, `findDuplicate()`,
   `isOutlier()`, `latestVerdict()`.
3. **Introduce Parameter Object** - the checked request values travel as one small record, `ValidObservation`,
   instead of seven loose variables.
4. **Replace nested if/else with early returns** - the duplicate and the flagged cases return early, so the
   normal path (analyse, then check alerts) reads straight down.
5. **Move the transaction** - `@Transactional` is now on `ObservationService.record()`.

## After

```java
@PostMapping
public ObservationResponse submit(@AuthenticationPrincipal AuthenticatedUser caller,
                                  @RequestBody ObservationRequest request) {
    return observationService.record(caller.id(), request);
}
```

```java
@Transactional
public ObservationResponse record(Long userId, ObservationRequest request) {
    User user = userRepository.findById(userId).orElseThrow(NotLoggedInException::new);
    ValidObservation input = validate(request);
    Store store = findSupportedStore(input.url());
    Product product = findOrCreateProduct(store, input);
    Instant now = Instant.now();

    Optional<PriceObservation> recent = findDuplicate(product, user, now);
    if (recent.isPresent()) {
        return /* duplicate answer with the existing verdict (FR-12) */;
    }
    BigDecimal previousPrice = /* last accepted price, or null */;
    PriceObservation observation = new PriceObservation(product, user, input.price(),
            input.claimedOriginalPrice(), input.discountBadgeShown(), now);
    if (isOutlier(previousPrice, input.price())) {
        observation.markFlagged();
    }
    PriceObservation saved = observationRepository.save(observation);
    if (!saved.isAccepted()) {
        return /* "held for review" answer (FR-13) */;
    }
    VerdictResponse verdict = VerdictResponse.from(discountAnalysisService.analyse(saved));
    watchlistService.checkAlerts(product, previousPrice, saved.getPrice());
    return /* "Price recorded" answer with the verdict */;
}
```

## Result

| Measure | Before | After |
|---------|--------|-------|
| Lines in the controller method | about 100 | 1 |
| Controller dependencies | 8 (5 repositories) | 1 (the service) |
| Repositories used by controllers | 5 | 0 |
| Longest method | about 100 lines | `record()`, about 30 lines |
| Behaviour tests | 17, through the controller | the same 17, through the service - all pass |
| Tests possible for single rules | 0 | 2 new: `isOutlier()` and `domainOf()` on their own |

**How we know the behaviour did not change:** the 17 test cases written for the first version (invalid prices,
unsupported store, missing SKU, new product, duplicate within 6 hours, 60 % outlier, the 60.001 % boundary of bug B2,
claimed price ignored, verdict and alert calls) were moved unchanged to `ObservationServiceTest`; only the call
`controller.submit(caller, ...)` became `service.record(1L, ...)`. All 101 server tests pass after the change.
