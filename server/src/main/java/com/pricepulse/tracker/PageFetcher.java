package com.pricepulse.tracker;

import com.pricepulse.exception.PageFetchException;

import java.net.URI;
import java.util.List;

/**
 * Reads web pages for the tracker. An interface, so the services can be tested with prepared pages
 * and no network (HttpPageFetcher is the real one).
 */
public interface PageFetcher {

    /** A shop page. Obeys the shop's robots.txt. */
    FetchedPage fetchPage(URI uri) throws PageFetchException;

    /** The Internet Archive's API or an archived copy (archive.org, not the shop, is contacted). */
    FetchedPage fetchFromArchive(URI uri) throws PageFetchException;

    /** The sitemap addresses a shop lists in its robots.txt (empty if none or unreadable). */
    List<String> sitemapsOf(URI site);
}
