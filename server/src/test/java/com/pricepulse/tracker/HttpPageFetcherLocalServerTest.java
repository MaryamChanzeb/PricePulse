package com.pricepulse.tracker;

import com.pricepulse.exception.PageFetchException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.GZIPOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * HttpPageFetcher against a real HTTP server on this computer (the JDK's small built-in server), listed in
 * allowed-local-hosts like the Sample Store. Checks what only a real connection shows: compressed pages,
 * robots.txt, redirects and the size limit.
 */
class HttpPageFetcherLocalServerTest {

    private HttpServer server;
    private String base;
    private HttpPageFetcher fetcher;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/robots.txt", exchange -> send(exchange, 200, "User-agent: *\nDisallow: /private/\n", false));
        server.createContext("/products/zipped", exchange -> send(exchange, 200, "<h1>Zipped page</h1>", true));
        server.createContext("/products/plain", exchange -> send(exchange, 200, "<h1>Plain page</h1>", false));
        server.createContext("/products/big", exchange -> send(exchange, 200, "x".repeat(3 * 1024), false));
        server.createContext("/private/page", exchange -> send(exchange, 200, "secret", false));
        server.createContext("/moved", exchange -> {
            exchange.getResponseHeaders().add("Location", "/products/plain");
            exchange.sendResponseHeaders(301, -1);
            exchange.close();
        });
        server.createContext("/to-internal", exchange -> {
            exchange.getResponseHeaders().add("Location", "http://10.0.0.1/admin");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.start();
        String authority = "localhost:" + server.getAddress().getPort();
        base = "http://" + authority;
        fetcher = new HttpPageFetcher(new TrackerConfig(true, 100, 100, 60, 5, 20, 0, 5, 2, "PricePulse/1.0 (test)",
                List.of(authority), true, 20, true, "https://web.archive.org", 60, 5)); // 2 KB size limit
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private static void send(HttpExchange exchange, int status, String text, boolean gzip) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (gzip) {
            ByteArrayOutputStream packed = new ByteArrayOutputStream();
            try (GZIPOutputStream zip = new GZIPOutputStream(packed)) {
                zip.write(bytes);
            }
            bytes = packed.toByteArray();
            exchange.getResponseHeaders().add("Content-Encoding", "gzip");
        }
        exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream body = exchange.getResponseBody()) {
            body.write(bytes);
        }
    }

    @Test
    void aCompressedPageIsUnpacked() {
        // the Internet Archive sends saved pages gzip-compressed even when not asked (found in the live test)
        assertThat(fetcher.fetchPage(URI.create(base + "/products/zipped")).body()).isEqualTo("<h1>Zipped page</h1>");
    }

    @Test
    void redirectsAreFollowedButNeverIntoAPrivateNetwork() {
        FetchedPage page = fetcher.fetchPage(URI.create(base + "/moved"));
        assertThat(page.body()).isEqualTo("<h1>Plain page</h1>");
        assertThat(page.uri().getPath()).isEqualTo("/products/plain");

        assertThatThrownBy(() -> fetcher.fetchPage(URI.create(base + "/to-internal")))
                .isInstanceOf(PageFetchException.class).hasMessageContaining("private network");
    }

    @Test
    void robotsTxtIsObeyedForShopPagesOnly() {
        assertThatThrownBy(() -> fetcher.fetchPage(URI.create(base + "/private/page")))
                .isInstanceOf(PageFetchException.class).hasMessageContaining("robots.txt");
        assertThat(fetcher.fetchFromArchive(URI.create(base + "/private/page")).body()).isEqualTo("secret");
    }

    @Test
    void aPageOverTheSizeLimitIsNotRead() {
        assertThatThrownBy(() -> fetcher.fetchPage(URI.create(base + "/products/big")))
                .isInstanceOf(PageFetchException.class).hasMessageContaining("larger than 2 KB");
    }
}
