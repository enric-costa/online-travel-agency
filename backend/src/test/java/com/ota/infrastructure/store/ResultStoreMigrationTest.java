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

/** Applies the V1 migration to an empty Postgres and checks the schema through the catalog. */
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

        assertThat(tables).contains("result_set", "offer", "offer_carrier", "provider_status");
    }

    @Test
    void recordsTheMigrationAsApplied() throws SQLException {
        var versions = query("select version from flyway_schema_history where success");

        assertThat(versions).containsExactly("1", "2", "3", "4", "5");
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
        assertThat(primaryKey("provider_status")).containsExactly("result_set_id", "provider");
    }

    @Test
    void dropsTheCarrierPrimaryKeyNoQueryReads() throws SQLException {
        // V5 (spec 016, task 8.4): offer_carrier keeps only the keyset index, which leads with result_set_id.
        assertThat(primaryKey("offer_carrier")).isEmpty();
        assertThat(query("select indexname from pg_indexes where tablename = 'offer_carrier'"))
                .containsExactly("offer_carrier_keyset_idx");
        assertThat(query("select indexname from pg_indexes where tablename in ('offer', 'result_set') order by 1"))
                .containsExactly("offer_keyset_idx", "offer_pkey", "result_set_expiry_idx", "result_set_lookup_idx",
                        "result_set_pkey");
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
    void deletingAResultSetRemovesItsRowsWithoutPerRowForeignKeys() throws SQLException {
        // V4 trades the per-row foreign keys of the bulk-written tables for one delete trigger (spec 016, task 8.3).
        var foreignKeys = query("select conrelid::regclass::text from pg_constraint where contype = 'f'");
        assertThat(foreignKeys).containsExactly("provider_status");
        var triggers = query("select tgname from pg_trigger where tgrelid = 'result_set'::regclass and not tgisinternal");
        assertThat(triggers).containsExactly("result_set_delete_rows");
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
