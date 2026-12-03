package com.pricepulse.tracker;

import com.pricepulse.exception.PageFetchException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/**
 * Reads pages over HTTP for the tracker, safely:
 *  - only http/https on the normal ports, and never an address inside a private network (the page addresses come
 *    from shoppers, so without this check anyone could make the server read internal pages);
 *    local test addresses are allowed only when listed in pricepulse.tracker.allowed-local-hosts;
 *  - follows at most 3 redirects, checking every new address the same way;
 *  - obeys each shop's robots.txt (kept for 12 hours);
 *  - time limit per request and a size limit per page; it introduces itself with its own User-Agent.
 */
@Component
public class HttpPageFetcher implements PageFetcher {

    private static final int MAX_REDIRECTS = 3;
    private static final Duration ROBOTS_KEPT_FOR = Duration.ofHours(12);
    private static final Pattern CHARSET = Pattern.compile("charset=([\\w.:-]+)", Pattern.CASE_INSENSITIVE);

    private record CachedRobots(RobotsRules rules, Instant readAt) {
    }

    private final TrackerConfig config;
    private final HttpClient client;
    private final Map<String, CachedRobots> robotsBySite = new ConcurrentHashMap<>();

    public HttpPageFetcher(TrackerConfig config) {
        this.config = config;
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(config.timeoutSeconds()))
                .followRedirects(HttpClient.Redirect.NEVER) // redirects are followed by hand, each one checked
                .build();
    }

    @Override
    public FetchedPage fetchPage(URI uri) {
        return get(uri, true);
    }

    @Override
    public FetchedPage fetchFromArchive(URI uri) {
        return get(uri, false);
    }

    @Override
    public List<String> sitemapsOf(URI site) {
        try {
            return robotsFor(site).sitemaps();
        } catch (PageFetchException notAllowed) {
            return List.of();
        }
    }

    private FetchedPage get(URI start, boolean obeyRobots) {
        URI current = start;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            checkAddressAllowed(current);
            if (obeyRobots && !robotsFor(current).allows(pathAndQuery(current))) {
                throw new PageFetchException("The shop's robots.txt does not allow reading " + current.getPath());
            }
            HttpResponse<InputStream> response = send(current);
            int status = response.statusCode();
            if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                closeQuietly(response.body());
                String location = response.headers().firstValue("Location")
                        .orElseThrow(() -> new PageFetchException("Redirect without an address", status));
                current = current.resolve(location.trim());
                continue;
            }
            try (InputStream body = decoded(response)) {
                if (status != 200) {
                    throw new PageFetchException("The site answered HTTP " + status, status);
                }
                int maxBytes = config.maxPageKb() * 1024;
                byte[] bytes = body.readNBytes(maxBytes + 1);
                if (bytes.length > maxBytes) {
                    throw new PageFetchException("The page is larger than " + config.maxPageKb() + " KB");
                }
                String contentType = response.headers().firstValue("Content-Type").orElse("");
                return new FetchedPage(current, contentType, new String(bytes, charsetOf(contentType)));
            } catch (IOException readFailed) {
                throw new PageFetchException("The page could not be read completely");
            }
        }
        throw new PageFetchException("Too many redirects");
    }

    /**
     * The page as text bytes. Sites (and the Internet Archive, even when not asked) often send pages compressed;
     * Java's HTTP client does not unpack them, so gzip and deflate are unpacked here. The size limit applies to
     * the unpacked page.
     */
    static InputStream decoded(HttpResponse<InputStream> response) throws IOException {
        String encoding = response.headers().firstValue("Content-Encoding").orElse("").trim().toLowerCase(Locale.ROOT);
        InputStream raw = response.body();
        return switch (encoding) {
            case "gzip", "x-gzip" -> new GZIPInputStream(raw);
            case "deflate" -> new InflaterInputStream(raw);
            case "", "identity" -> raw;
            default -> {
                raw.close();
                throw new PageFetchException("The page uses an unknown compression (" + encoding + ")");
            }
        };
    }

    private HttpResponse<InputStream> send(URI uri) {
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(config.timeoutSeconds()))
                .header("User-Agent", config.userAgent())
                .header("Accept-Encoding", "gzip, deflate")
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,application/json;q=0.8,*/*;q=0.5")
                .GET()
                .build();
        try {
            return client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException unreachable) {
            throw new PageFetchException("Could not reach " + uri.getHost() + " (" + unreachable.getClass().getSimpleName() + ")");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new PageFetchException("Stopped while reading " + uri.getHost());
        }
    }

    // ---------- robots.txt ----------

    private RobotsRules robotsFor(URI page) {
        checkAddressAllowed(page);
        String site = page.getScheme().toLowerCase(Locale.ROOT) + "://" + page.getRawAuthority().toLowerCase(Locale.ROOT);
        CachedRobots cached = robotsBySite.get(site);
        if (cached != null && cached.readAt().plus(ROBOTS_KEPT_FOR).isAfter(Instant.now())) {
            return cached.rules();
        }
        RobotsRules rules;
        try {
            rules = RobotsRules.parse(get(URI.create(site + "/robots.txt"), false).body(), "pricepulse");
        } catch (PageFetchException failed) {
            // 4xx (usually 404): the site has no rules for robots. No answer or 5xx: read nothing, to be safe.
            rules = failed.getStatus() >= 400 && failed.getStatus() < 500 ? RobotsRules.allowAll() : RobotsRules.denyAll();
        }
        robotsBySite.put(site, new CachedRobots(rules, Instant.now()));
        return rules;
    }

    private static String pathAndQuery(URI uri) {
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        return uri.getRawQuery() == null ? path : path + "?" + uri.getRawQuery();
    }

    // ---------- which addresses may be read ----------

    /** Throws when the address is not a public web address (or a listed local test address). */
    void checkAddressAllowed(URI uri) {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost();
        if (!(scheme.equals("http") || scheme.equals("https")) || host == null || host.isBlank()) {
            throw new PageFetchException("Not a web address");
        }
        String authority = host.toLowerCase(Locale.ROOT) + (uri.getPort() == -1 ? "" : ":" + uri.getPort());
        if (config.allowedLocalHosts().stream().anyMatch(allowed -> allowed.equalsIgnoreCase(authority))) {
            return; // a local test address the settings allow, e.g. the Sample Store on localhost:8080
        }
        int port = uri.getPort();
        if (port != -1 && port != 80 && port != 443) {
            throw new PageFetchException("Only the normal web ports 80 and 443 are read");
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException unknown) {
            throw new PageFetchException("Unknown site " + host);
        }
        for (InetAddress address : addresses) {
            if (isPrivate(address)) {
                throw new PageFetchException("Addresses inside a private network are not read");
            }
        }
    }

    static boolean isPrivate(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address) {
            int first = bytes[0] & 0xff;
            int second = bytes[1] & 0xff;
            return first == 0 || (first == 100 && second >= 64 && second <= 127); // 0.0.0.0/8, 100.64.0.0/10
        }
        return (bytes[0] & 0xfe) == 0xfc; // IPv6 unique local fc00::/7
    }

    private static Charset charsetOf(String contentType) {
        Matcher matcher = CHARSET.matcher(contentType);
        if (matcher.find()) {
            try {
                return Charset.forName(matcher.group(1).replace("\"", ""));
            } catch (RuntimeException unknownCharset) {
                return StandardCharsets.UTF_8;
            }
        }
        return StandardCharsets.UTF_8;
    }

    private static void closeQuietly(InputStream body) {
        try {
            body.close();
        } catch (IOException ignored) {
            // nothing to do: the redirect's body is not needed
        }
    }
}
