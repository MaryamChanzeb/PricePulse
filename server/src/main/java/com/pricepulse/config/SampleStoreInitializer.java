package com.pricepulse.config;

import com.pricepulse.service.SampleStoreService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * Gives the Sample Store its products and three weeks of regular prices when the server starts. Adds only what is
 * missing, so a restart changes nothing. SAMPLE_STORE_SEED=false switches it off. A failure never stops the server.
 */
@Component
public class SampleStoreInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SampleStoreInitializer.class);

    private final SampleStoreService sampleStore;
    private final boolean enabled;

    public SampleStoreInitializer(SampleStoreService sampleStore,
                                  @Value("${pricepulse.sample-store.seed-on-startup:true}") boolean enabled) {
        this.sampleStore = sampleStore;
        this.enabled = enabled;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) {
            return;
        }
        try {
            int seeded = sampleStore.seedMissing(Instant.now());
            log.info("Sample Store is ready (price history added for {} products)", seeded);
        } catch (RuntimeException failed) {
            log.warn("Sample Store could not be prepared; everything else works", failed);
        }
    }
}
