package com.ota.infrastructure.store;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Applies the migrations to an empty Postgres and checks the schema through the catalog. */
@Testcontainers
class ResultStoreMigrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @BeforeAll
    static void migrate() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .load()
                .migrate();
    }

    @Test
    void createsTheResultStoreTables() throws SQLException {
        var tables = query("select table_name from information_schema.tables where table_schema = 'public'");

        assertThat(tables).contains("result_set", "offer", "offer_carrier")
                .doesNotContain("provider_status", "offer_staging");
    }

    @Test
    void recordsTheMigrationAsApplied() throws SQLException {
        var versions = query("select version from flyway_schema_history where success");

        assertThat(versions).containsExactly("1", "2");
    }

    @Test
    void offerHasASurchargeColumnOfTheRightType() throws SQLException {
        var columns = query("""
                select data_type || ' ' || numeric_precision || ',' || numeric_scale || ' null=' || is_nullable
                    || ' default=' || column_default
                from information_schema.columns
                where table_name = 'offer' and column_name = 'surcharge'
                """);

        assertThat(columns).containsExactly("numeric 12,2 null=NO default=0");
    }

    @Test
    void surchargeCheckConstraintRejectsNegativeValues() throws SQLException {
        var resultSetId = insertResultSet();

        assertThatThrownBy(() -> execute(offerInsert(resultSetId, "negative", ", surcharge", ", -0.01")))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("offer_surcharge_check");
        execute(offerInsert(resultSetId, "zero", ", surcharge", ", 0"));
        execute(offerInsert(resultSetId, "positive", ", surcharge", ", 45.00"));
    }

    @Test
    void anOfferInsertedWithoutASurchargeGetsZero() throws SQLException {
        var resultSetId = insertResultSet();

        execute(offerInsert(resultSetId, "legacy", "", ""));

        assertThat(query("select surcharge::text from offer where result_set_id = '%s' and id = 'legacy'"
                        .formatted(resultSetId)))
                .containsExactly("0.00");
    }

    private static UUID insertResultSet() throws SQLException {
        var id = UUID.randomUUID();
        execute("""
                insert into result_set (id, search_date, origin, destination, status, partial, created_at, expires_at)
                values ('%s', '2026-01-01', 'LIS', 'FCO', 'ready', false, now(), now() + interval '1 hour')
                """.formatted(id));
        return id;
    }

    private static String offerInsert(UUID resultSetId, String offerId, String extraColumn, String extraValue) {
        return """
                insert into offer (result_set_id, id, final_price, base_price, currency, markup_percent, provider,
                                   provider_offer_id, segments%s)
                values ('%s', '%s', 100.00, 100.00, 'EUR', 0, 'ALPHA', 'p-1', '[]'::jsonb%s)
                """.formatted(extraColumn, resultSetId, offerId, extraValue);
    }

    @Test
    void carrierRowsHaveAPriceAndAKeysetIndex() throws SQLException {
        assertThat(query("select column_name from information_schema.columns "
                        + "where table_name = 'offer_carrier' and column_name = 'final_price' and is_nullable = 'NO'"))
                .containsExactly("final_price");
        assertThat(query("select indexname from pg_indexes where indexname = 'offer_carrier_keyset_idx'"))
                .containsExactly("offer_carrier_keyset_idx");
    }

    @Test
    void definesThePrimaryKeys() throws SQLException {
        assertThat(primaryKey("result_set")).containsExactly("id");
        assertThat(primaryKey("offer")).containsExactly("result_set_id", "id");
    }

    @Test
    void carrierRowsAreUniquePerOfferAndCarrier() throws SQLException {
        assertThat(primaryKey("offer_carrier")).containsExactly("result_set_id", "offer_id", "carrier_code");
        assertThat(query("select indexname from pg_indexes where tablename in ('offer', 'offer_carrier', 'result_set') "
                        + "order by 1"))
                .containsExactly("offer_carrier_keyset_idx", "offer_carrier_pkey", "offer_keyset_idx", "offer_pkey",
                        "result_set_expiry_idx", "result_set_lookup_idx", "result_set_pkey");
    }

    @Test
    void definesTheKeysetIndexOnPriceThenId() throws SQLException {
        assertThat(indexColumns("offer_keyset_idx")).containsExactly("result_set_id", "final_price", "id");
    }

    @Test
    void definesTheLookupIndexForTheNewestReadySet() throws SQLException {
        assertThat(indexColumns("result_set_lookup_idx"))
                .containsExactly("search_date", "origin", "destination", "created_at");
        assertThat(query("select indexdef from pg_indexes where indexname = 'result_set_lookup_idx'").getFirst())
                .contains("created_at DESC")
                .contains("WHERE (status = 'ready'");
    }

    @Test
    void definesTheExpiryIndex() throws SQLException {
        assertThat(indexColumns("result_set_expiry_idx")).containsExactly("expires_at");
    }

    @Test
    void ordersOfferIdsByBytes() throws SQLException {
        var collations = query("""
                select collation_name from information_schema.columns
                where table_name = 'offer' and column_name = 'id'
                """);

        assertThat(collations).containsExactly("C");
    }

    @Test
    void deletingAResultSetCascadesToItsRows() throws SQLException {
        var foreignKeys = query("select conrelid::regclass::text || ' on delete ' || confdeltype::text "
                + "from pg_constraint where contype = 'f' order by 1");
        assertThat(foreignKeys).containsExactly("offer on delete c", "offer_carrier on delete c");
    }

    private static List<String> primaryKey(String table) throws SQLException {
        return query("""
                select a.attname
                from pg_index i
                join pg_attribute a on a.attrelid = i.indrelid and a.attnum = any(i.indkey)
                where i.indrelid = '%s'::regclass and i.indisprimary
                order by array_position(i.indkey::int2[], a.attnum)
                """.formatted(table));
    }

    private static List<String> indexColumns(String index) throws SQLException {
        return query("""
                select a.attname
                from pg_index i
                join pg_attribute a on a.attrelid = i.indrelid and a.attnum = any(i.indkey)
                where i.indexrelid = '%s'::regclass
                order by array_position(i.indkey::int2[], a.attnum)
                """.formatted(index));
    }

    private static void execute(String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection(
                        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static List<String> query(String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection(
                        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                var statement = connection.createStatement();
                ResultSet rows = statement.executeQuery(sql)) {
            var values = new ArrayList<String>();
            while (rows.next()) {
                values.add(rows.getString(1));
            }
            return values;
        }
    }
}
