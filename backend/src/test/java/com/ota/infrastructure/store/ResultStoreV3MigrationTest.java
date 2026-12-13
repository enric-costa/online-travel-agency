package com.ota.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.Direction;
import com.ota.domain.OfferFilter;
import com.ota.domain.ReadySetRef;
import com.ota.domain.SearchKey;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Spec 016, requirement 6.6: V3 applies to a V2 database holding data and keeps that data readable. */
@Testcontainers
class ResultStoreV3MigrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static final String RESULT_SET = "00000000-0000-0000-0000-000000000003";

    @Test
    void v3AddsTheStagingTableAndTheV2DataStaysReadable() {
        flyway().target("2").load().migrate();
        var dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        JdbcClient jdbc = JdbcClient.create(dataSource);
        jdbc.sql("""
                insert into result_set (id, search_date, origin, destination, status, partial, offer_count,
                                        created_at, expires_at)
                values ('%s', '2030-01-01', 'MAD', 'BCN', 'ready', false, 1, now(), now() + interval '1 hour')
                """.formatted(RESULT_SET)).update();
        jdbc.sql("""
                insert into offer (result_set_id, id, final_price, base_price, currency, markup_percent,
                                   provider, provider_offer_id, segments)
                values ('%s', 'offer-1', 123.45, 100.00, 'EUR', 23.450, 'ALPHA', 'a-1',
                        '[{"carrierCode":"IB","carrierName":"Iberia","flightNumber":"IB1","origin":"MAD",
                           "destination":"BCN","departure":"2030-01-02T10:00:00Z","arrival":"2030-01-02T11:00:00Z"}]'::jsonb)
                """.formatted(RESULT_SET)).update();
        jdbc.sql("insert into offer_carrier (result_set_id, offer_id, carrier_code, final_price) "
                + "values ('%s', 'offer-1', 'IB', 123.45)".formatted(RESULT_SET)).update();
        jdbc.sql("insert into provider_status (result_set_id, provider, status, elapsed_ms) "
                + "values ('%s', 'ALPHA', 'SUCCESS', 12)".formatted(RESULT_SET)).update();

        flyway().load().migrate();

        assertThat(jdbc.sql("select count(*) from offer_staging").query(Long.class).single()).isZero();
        PostgresResultStore store = new PostgresResultStore(dataSource);
        Optional<ReadySetRef> ref = store.findReady(
                new SearchKey(LocalDate.of(2030, 1, 1), "MAD", "BCN"), Instant.now());
        assertThat(ref).isPresent();
        var page = store.readPage(ref.get(), OfferFilter.NONE, Direction.FORWARD, Optional.empty(), 10);
        assertThat(page.offers()).singleElement().satisfies(offer -> {
            assertThat(offer.itineraryId()).isEqualTo("offer-1");
            assertThat(offer.finalPrice().amount()).isEqualByComparingTo("123.45");
        });
        // Removing the set cascades to the new table as well.
        jdbc.sql("delete from result_set").update();
        assertThat(jdbc.sql("select count(*) from offer").query(Long.class).single()).isZero();
    }

    private static FluentConfiguration flyway() {
        return Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
