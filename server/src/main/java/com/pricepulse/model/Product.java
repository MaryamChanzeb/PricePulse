package com.pricepulse.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.Instant;

/** One product of one store, identified by the store's own SKU. Created the first time it is seen (FR-14). */
@Entity
@Table(name = "products")
public class Product {

    /**
     * A product seen only on a product card in a shop's grid has no store SKU yet: it gets "page:" + the page path
     * (the same form StructuredDataPageReader uses). Its first product-page visit gives it the real SKU.
     */
    public static final String PLACEHOLDER_SKU_PREFIX = "page:";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "store_id", nullable = false)
    private Store store;

    @Column(name = "store_sku", nullable = false, length = 100)
    private String storeSku;

    @Column(nullable = false, length = 500)
    private String title;

    @Column(nullable = false, length = 1000)
    private String url;

    @Column(name = "image_url", length = 1000)
    private String imageUrl;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** When the automatic tracker last re-read this page (null = never). */
    @Column(name = "last_tracked_at")
    private Instant lastTrackedAt;

    /** When the Internet Archive was last asked for older prices of this page (null = never). */
    @Column(name = "archive_checked_at")
    private Instant archiveCheckedAt;

    protected Product() {
    }

    public Product(Store store, String storeSku, String title, String url, String imageUrl) {
        this.store = ModelChecks.requireValue(store, "store");
        this.storeSku = ModelChecks.requireText(storeSku, "storeSku");
        this.title = ModelChecks.requireText(title, "title");
        this.url = ModelChecks.requireText(url, "url");
        this.imageUrl = (imageUrl == null || imageUrl.isBlank()) ? null : imageUrl.trim();
        this.createdAt = Instant.now();
    }

    /**
     * Stores rename products and change image links. When a later observation carries newer details,
     * the title, url and image are refreshed; the store and SKU (the identity) never change.
     */
    public void refreshDetails(String newTitle, String newUrl, String newImageUrl) {
        if (newTitle != null && !newTitle.isBlank()) {
            this.title = newTitle.trim();
        }
        if (newUrl != null && !newUrl.isBlank()) {
            this.url = newUrl.trim();
        }
        if (newImageUrl != null && !newImageUrl.isBlank()) {
            this.imageUrl = newImageUrl.trim();
        }
    }

    public boolean hasPlaceholderSku() {
        return storeSku.startsWith(PLACEHOLDER_SKU_PREFIX);
    }

    /**
     * The product page showed the real SKU of a product first seen on a product card. Only a placeholder SKU is
     * replaced, so a known product's identity never changes. The caller makes sure no other product has that SKU.
     * @return true when the SKU was replaced
     */
    public boolean adoptSku(String realSku) {
        if (!hasPlaceholderSku() || realSku == null || realSku.isBlank() || realSku.startsWith(PLACEHOLDER_SKU_PREFIX)) {
            return false;
        }
        this.storeSku = realSku.trim();
        return true;
    }

    /** The tracker tried this page (whether or not it could read a price), so it is not retried at once. */
    public void markTracked(Instant when) {
        this.lastTrackedAt = ModelChecks.requireValue(when, "when");
    }

    /** The Internet Archive was asked once; it is not asked again automatically. */
    public void markArchiveChecked(Instant when) {
        this.archiveCheckedAt = ModelChecks.requireValue(when, "when");
    }

    public boolean isArchiveChecked() {
        return archiveCheckedAt != null;
    }

    public Instant getLastTrackedAt() {
        return lastTrackedAt;
    }

    public Instant getArchiveCheckedAt() {
        return archiveCheckedAt;
    }

    public Long getId() {
        return id;
    }

    public Store getStore() {
        return store;
    }

    public String getStoreSku() {
        return storeSku;
    }

    public String getTitle() {
        return title;
    }

    public String getUrl() {
        return url;
    }

    public String getImageUrl() {
        return imageUrl;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
