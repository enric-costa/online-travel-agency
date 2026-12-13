package com.ota.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Upgrades a V1 store holding data to V2 and checks the carrier rows were backfilled. */
@Testcontainers
class ResultStoreV2MigrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static final String RESULT_SET = "00000000-0000-0000-0000-000000000001";

    @Test
    void backfillsCarrierRowsWithTheOfferPriceAndAddsTheIndex() throws SQLException {
        flyway().target("1").load().migrate();
        execute("""
                insert into result_set (id, search_date, origin, destination, status, partial, offer_count,
                                        created_at, expires_at)
                values ('%s', '2030-01-01', 'MAD', 'BCN', 'ready', false, 1, now(), now() + interval '1 hour')
                """.formatted(RESULT_SET));
        execute("""
                insert into offer (result_set_id, id, final_price, base_price, currency, markup_percent,
                                   provider, provider_offer_id, segments)
                values ('%s', 'offer-1', 123.45, 100.00, 'EUR', 23.450, 'alpha', 'a-1', '[]'::jsonb)
                """.formatted(RESULT_SET));
        execute("""
                insert into offer_carrier (result_set_id, offer_id, carrier_code)
                values ('%1$s', 'offer-1', 'IB'), ('%1$s', 'offer-1', 'VY')
                """.formatted(RESULT_SET));

        flyway().load().migrate();

        assertThat(query("select carrier_code || '=' || final_price from offer_carrier order by carrier_code"))
                .containsExactly("IB=123.45", "VY=123.45");
        assertThat(query("select is_nullable from information_schema.columns "
                        + "where table_name = 'offer_carrier' and column_name = 'final_price'"))
                .containsExactly("NO");
        assertThat(query("select indexname from pg_indexes where indexname = 'offer_carrier_keyset_idx'"))
                .containsExactly("offer_carrier_keyset_idx");
    }

    private static org.flywaydb.core.api.configuration.FluentConfiguration flyway() {
        return Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static void execute(String sql) throws SQLException {
        try (Connection connection = connect();
                var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static List<String> query(String sql) throws SQLException {
        try (Connection connection = connect();
                var statement = connection.createStatement();
                var rows = statement.executeQuery(sql)) {
            var values = new ArrayList<String>();
            while (rows.next()) {
                values.add(rows.getString(1));
            }
            return values;
        }
    }
}
