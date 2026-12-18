package com.markseal.demo;

import com.markseal.ingest.IngestService;
import com.markseal.ingest.SeriesRepository;
import com.markseal.seal.BatchRepository;
import com.markseal.seal.SealService;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Seeds the synthetic demo results at startup when markseal.demo.seed (SEED_DEMO_DATA) is true. */
@Configuration
@ConditionalOnBooleanProperty("markseal.demo.seed")
public class DemoSeedConfig {

    @Bean
    DemoSeeder demoSeeder(SeriesRepository seriesRepository, BatchRepository batches, IngestService ingest,
                          SealService sealService) {
        return new DemoSeeder(seriesRepository, batches, ingest, sealService);
    }

    @Bean
    ApplicationRunner seedDemoData(DemoSeeder seeder) {
        return args -> seeder.seed();
    }
}
