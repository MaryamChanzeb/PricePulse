# Changes since Assignment 3 (SRS and SDS v1.0)

One line per change with its reason. The SRS and SDS are otherwise followed as submitted.

| # | Document and section | Change | Reason |
|---|----------------------|--------|--------|
| 1 | SDS 8 | `AccessDeniedException` is named `RoleAccessDeniedException` | Spring Security already has a class called `AccessDeniedException`; two classes with one name cause wrong imports. |
| 2 | SDS 8 | All custom exceptions extend one abstract `ApiException` that knows its HTTP status | `GlobalExceptionHandler` needs one method for all of them instead of one per class; another use of polymorphism. |
| 3 | SRS 2.2 | The Admin account is created by the server at startup from `ADMIN_EMAIL` and `ADMIN_PASSWORD`, not by `seed.sql` | A seed script would have to contain a password hash, i.e. a secret in the repository (NFR-02). |
| 4 | SDS 2.2 | Extra package `com.pricepulse.dto` for request and response records | Keeps JSON shapes separate from the entities, so entities never leak password hashes to the client. |
| 5 | SDS 3.1, Figure 2 | `Shopper.watchLimit` is not a field; the limit 20 is `pricepulse.rules.watchlist-limit` | Thresholds belong in configuration (SDS 7, NFR-07); the same for every shopper. |
| 6 | SDS 5.1 | A third store row "Sample Store (test pages)" (`localhost:8080`) and `seed_sample_history.sql` with labelled SAMPLE DATA | SRS 6 "Early data": every verdict type must be shown without waiting weeks for real history. |
| 7 | SDS 6 | Shopper endpoints (`/api/**` except auth and admin) require the SHOPPER role; admin endpoints require ADMIN | Follows the "Role" column of SDS 6 exactly; noted because an Admin therefore cannot use the shopper extension. |
| 8 | SDS 6 | Extra endpoint `GET /api/notifications` (list) | The popup and the dashboard panel need the list of notifications, not only the count and the live stream. |
| 9 | SDS 8 | Extra exceptions `DuplicateStoreException` (409) and `NotLoggedInException` (401) | Adding an existing store domain, and a valid token whose account was deleted, each need a clear message. |
| 10 | SRS FR-37 | Approving a flagged price does not create a verdict at that moment; the price counts in every later analysis | A verdict made for an old price would replace the product's current verdict on the dashboard. |
| 11 | SDS 2.1 | Admin endpoints are protected twice: the URL rule in SecurityConfig and `user.canReviewObservations()` in AdminService | Defence in depth; also uses the User polymorphism of SDS 3.1. |
| 12 | SRS FR-07, FR-08, FR-11; SDS 3.4 | Works on any shop, not only Daraz: a `GenericAdapter` reads the standard product data (schema.org Product, microdata, Open Graph price tags) that most shops publish. The shopper turns a shop on in the popup ("Turn on for this site"); Chrome asks permission for that one site, and only then is the page read. A shop the server has not seen before is added to the store list automatically; a store the Admin disabled is still refused (422). | The team wanted Price Pulse to work on brand websites as well as Daraz. Privacy (NFR-03) is kept because nothing is read on a site the shopper did not turn on, and admin control (FR-38) is kept through "disable". |
