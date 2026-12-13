package com.ota.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Plan tests of spec 014: on a 200,000-offer set with a rare carrier (1 percent), the filtered page
 * queries are served by the keyset indexes and read a number of rows that depends on the page size,
 * not on the size of the set. They explain the exact SQL of {@link PostgresResultStore#filteredPageSql}.
 */
@Testcontainers
class PostgresResultStoreFilterPlanTest {

    private static final int OFFERS = 200_000;
    private static final int PAGE_SIZE = 25;
    private static final int ROW_LIMIT = PAGE_SIZE + 1;
    private static final String CARRIER_INDEX = "offer_carrier_keyset_idx";
    private static final String KEYSET_INDEX = "offer_keyset_idx";
    private static final String RARE = "ZZ";
    private static final String COMMON = "AA";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static final UUID SET_ID = UUID.randomUUID();
    private static JdbcClient jdbc;

    @BeforeAll
    static void storeLargeSet() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .load()
                .migrate();
        jdbc = JdbcClient.create(new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        jdbc.sql("""
                        insert into result_set
                            (id, search_date, origin, destination, status, partial, offer_count, created_at, expires_at)
                        values (?, date '2030-01-01', 'MAD', 'BCN', 'ready', false, ?,
                                now(), now() + interval '10 minutes')""")
                .param(SET_ID)
                .param(OFFERS)
                .update();
        // Prices spread over 5,000 values with ties, unrelated to the carrier.
        jdbc.sql("""
                        insert into offer
                            (result_set_id, id, final_price, base_price, currency, markup_percent,
                             provider, provider_offer_id, segments)
                        select ?, 'it-' || lpad(n::text, 7, '0'),
                               50 + ((n * 7919) % 5000) / 10.0, 40 + ((n * 7919) % 5000) / 10.0, 'EUR', 10,
                               'ALPHA', 'o-' || n, '[]'::jsonb
                        from generate_series(1, ?) as n""")
                .param(SET_ID)
                .param(OFFERS)
                .update();
        // Carrier mix: ZZ on 1 percent, CC on 10 percent, and AA or BB on the rest.
        jdbc.sql("""
                        insert into offer_carrier (result_set_id, offer_id, carrier_code, final_price)
                        select o.result_set_id, o.id, c.code, o.final_price
                        from offer o
                        cross join lateral (
                            select unnest(array_remove(array[
                                case when n % 100 = 0 then 'ZZ' when n % 2 = 0 then 'AA' else 'BB' end,
                                case when n % 10 = 0 then 'CC' end], null)) as code
                            from (select substr(o.id, 4)::int as n) x) c
                        where o.result_set_id = ?""")
                .param(SET_ID)
                .update();
        jdbc.sql("analyze offer").update();
        jdbc.sql("analyze offer_carrier").update();
    }

    /** <b>Validates: Requirements 8.5, 8.8, 13.2, 13.7</b> */
    @DisplayName("Feature: 014_search_filters_and_ui, one carrier uses the carrier index with no sort under the limit")
    @Test
    void oneCarrierUsesCarrierIndexWithoutSortUnderTheLimit() {
        for (boolean forward : new boolean[] {true, false}) {
            boolean positioned = !forward;
            List<Object> binds = new ArrayList<>(List.of(SET_ID, RARE));
            if (positioned) {
                binds.addAll(List.of(new BigDecimal("300.00"), "it-0100000"));
            }
            binds.addAll(List.of(ROW_LIMIT, SET_ID));
            JsonNode plan = explain(PostgresResultStore.filteredPageSql(forward, positioned, false, 1), binds);

            List<JsonNode> nodes = nodes(plan);
            assertThat(indexNames(nodes)).as("forward=%s plan:\n%s", forward, plan).contains(CARRIER_INDEX);
            JsonNode limit = nodes.stream()
                    .filter(n -> n.get("Node Type").asString().equals("Limit"))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("no Limit node in " + plan));
            assertThat(nodeTypes(nodes(limit))).as("sort under the limit, plan:\n%s", plan)
                    .noneMatch(t -> t.contains("Sort"));
            assertThat(scannedRows(nodes, CARRIER_INDEX)).as("rows read from %s\n%s", CARRIER_INDEX, plan)
                    .isLessThanOrEqualTo(ROW_LIMIT);
        }
    }

    /** <b>Validates: Requirements 3.5, 8.6, 8.8, 13.2, 13.7</b> */
    @DisplayName("Feature: 014_search_filters_and_ui, several carriers read a bounded number of rows")
    @Test
    void severalCarriersReadABoundedNumberOfRows() {
        List<String> carriers = List.of("CC", RARE, COMMON);
        List<Object> binds = new ArrayList<>();
        carriers.forEach(c -> binds.addAll(List.of(SET_ID, c, ROW_LIMIT)));
        binds.addAll(List.of(ROW_LIMIT, SET_ID));
        JsonNode plan = explain(PostgresResultStore.filteredPageSql(true, false, false, carriers.size()), binds);

        List<JsonNode> nodes = nodes(plan);
        assertThat(indexNames(nodes)).as("plan:\n%s", plan).contains(CARRIER_INDEX);
        assertThat(nodeTypes(nodes)).as("no sequential scan, plan:\n%s", plan).doesNotContain("Seq Scan");
        assertThat(scannedRows(nodes, CARRIER_INDEX)).as("rows read from %s\n%s", CARRIER_INDEX, plan)
                .isLessThanOrEqualTo(carriers.size() * ROW_LIMIT);
        assertThat(scannedRows(nodes, "offer_pkey")).as("offer rows fetched\n%s", plan)
                .isLessThanOrEqualTo(ROW_LIMIT);
    }

    /** <b>Validates: Requirements 8.5, 13.2</b> */
    @DisplayName("Feature: 014_search_filters_and_ui, max price only uses offer_keyset_idx")
    @Test
    void maxPriceOnlyUsesKeysetIndex() {
        List<Object> binds = List.of(SET_ID, new BigDecimal("300.00"), ROW_LIMIT);
        JsonNode plan = explain(PostgresResultStore.filteredPageSql(true, false, true, 0), binds);

        List<JsonNode> nodes = nodes(plan);
        assertThat(indexNames(nodes)).as("plan:\n%s", plan).contains(KEYSET_INDEX);
        assertThat(nodeTypes(nodes)).as("no sort, plan:\n%s", plan).noneMatch(t -> t.contains("Sort"));
        assertThat(scannedRows(nodes, KEYSET_INDEX)).as("rows read\n%s", plan).isLessThanOrEqualTo(ROW_LIMIT);
    }

    // ---- Helpers ----

    /** Runs {@code explain (analyze, format json)} so the plan reports the rows actually read. */
    private static JsonNode explain(String sql, List<Object> binds) {
        JdbcClient.StatementSpec spec = jdbc.sql("explain (analyze, format json) " + sql);
        for (Object bind : binds) {
            spec = spec.param(bind);
        }
        return JsonMapper.builder().build().readTree(spec.query(String.class).single()).get(0).get("Plan");
    }

    private static List<JsonNode> nodes(JsonNode plan) {
        List<JsonNode> into = new ArrayList<>();
        collect(plan, into);
        return into;
    }

    private static void collect(JsonNode plan, List<JsonNode> into) {
        into.add(plan);
        plan.path("Plans").forEach(child -> collect(child, into));
    }

    private static List<String> nodeTypes(List<JsonNode> nodes) {
        return nodes.stream().map(n -> n.get("Node Type").asString()).toList();
    }

    private static List<String> indexNames(List<JsonNode> nodes) {
        return nodes.stream().map(n -> n.path("Index Name").asString("")).toList();
    }

    /** Rows returned by the scans of an index, over all loops. */
    private static long scannedRows(List<JsonNode> nodes, String index) {
        return nodes.stream()
                .filter(n -> n.path("Index Name").asString("").equals(index))
                .mapToLong(n -> (long) (n.path("Actual Rows").asDouble(0) * n.path("Actual Loops").asDouble(1)))
                .sum();
    }
}
