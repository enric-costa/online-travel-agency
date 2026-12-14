package com.ota.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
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

        assertThat(versions).containsExactly("1");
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
