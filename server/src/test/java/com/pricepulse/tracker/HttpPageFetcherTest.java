package com.pricepulse.tracker;

import com.pricepulse.TestTracker;
import com.pricepulse.exception.PageFetchException;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Page addresses come from shoppers, so the server must never be used to read pages inside a private network.
 * Only IP addresses are used here, so the tests need no internet connection.
 */
class HttpPageFetcherTest {

    private final HttpPageFetcher fetcher = new HttpPageFetcher(TestTracker.defaults());

    @Test
    void privateAndLocalAddressesAreRefused() {
        for (String address : new String[] {"http://127.0.0.1/", "http://10.0.0.5/", "http://192.168.1.1/admin",
                "http://169.254.169.254/latest/meta-data", "http://[::1]/", "http://0.0.0.0/", "http://100.64.1.1/"}) {
            assertThatThrownBy(() -> fetcher.checkAddressAllowed(URI.create(address)))
                    .as(address).isInstanceOf(PageFetchException.class);
        }
    }

    @Test
    void onlyWebAddressesOnNormalPortsAreRead() {
        assertThatThrownBy(() -> fetcher.checkAddressAllowed(URI.create("ftp://93.184.216.34/file")))
                .isInstanceOf(PageFetchException.class);
        assertThatThrownBy(() -> fetcher.checkAddressAllowed(URI.create("http://93.184.216.34:22/")))
                .isInstanceOf(PageFetchException.class);
        assertThatCode(() -> fetcher.checkAddressAllowed(URI.create("https://93.184.216.34/products/a")))
                .doesNotThrowAnyException();
    }

    @Test
    void theLocalSampleStoreIsAllowedBecauseTheSettingsListIt() {
        assertThatCode(() -> fetcher.checkAddressAllowed(URI.create("http://localhost:8080/sample-store/desk-lamp.html")))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> fetcher.checkAddressAllowed(URI.create("http://localhost:9090/")))
                .isInstanceOf(PageFetchException.class);
    }

    @Test
    void addressRangesAreClassifiedCorrectly() throws Exception {
        assertThat(HttpPageFetcher.isPrivate(InetAddress.getByName("172.16.0.1"))).isTrue();
        assertThat(HttpPageFetcher.isPrivate(InetAddress.getByName("fd00::1"))).isTrue();
        assertThat(HttpPageFetcher.isPrivate(InetAddress.getByName("8.8.8.8"))).isFalse();
    }
}
