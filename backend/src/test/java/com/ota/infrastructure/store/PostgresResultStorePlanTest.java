package com.ota.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Plan test of spec 013 (requirements 2.4 and 11.6): on a large set, the page query is served by
 * {@code offer_keyset_idx} in index order, with no sort step. It explains the exact SQL the adapter
 * runs ({@link PostgresResultStore#pageSql}).
 */
@Testcontainers
class PostgresResultStorePlanTest {

    private static final int OFFERS = 200_000;
    private static final int PAGE_SIZE = 25;
    private static final String KEYSET_INDEX = "offer_keyset_idx";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static JdbcClient jdbc;
    private static final UUID SET_ID = UUID.randomUUID();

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
        // Set-based insert keeps this to a few seconds. About 5,000 distinct prices, so ties are heavy.
        jdbc.sql("""
                        insert into offer
                            (result_set_id, id, final_price, base_price, currency, markup_percent,
                             provider, provider_offer_id, segments)
                        select ?, 'it-' || lpad(n::text, 7, '0'),
                               50 + (n % 5000) / 10.0, 40 + (n % 5000) / 10.0, 'EUR', 10,
                               'ALPHA', 'o-' || n, '[]'::jsonb
                        from generate_series(1, ?) as n""")
                .param(SET_ID)
                .param(OFFERS)
                .update();
        jdbc.sql("analyze offer").update();
    }

    static Stream<Arguments> pageQueries() {
        // price 300.00 / id: a position in the middle of the order.
        List<Object> middle = List.of(new BigDecimal("300.00"), "it-0100000");
        return Stream.of(
                Arguments.of("forward, first page", true, List.of()),
                Arguments.of("forward, from the middle", true, middle),
                Arguments.of("backward, from the middle", false, middle));
    }

    /**
     * <b>Validates: Requirements 2.4, 11.6</b>
     */
    @DisplayName("Feature: 013_keyset_pagination, the page query uses offer_keyset_idx and no sort")
    @ParameterizedTest(name = "{0}")
    @MethodSource("pageQueries")
    void pageQueryUsesKeysetIndexWithoutSort(String name, boolean forward, List<Object> position) {
        JdbcClient.StatementSpec explain = jdbc.sql("explain (format json) " + PostgresResultStore.pageSql(forward, !position.isEmpty()))
                .param(SET_ID);
        for (Object value : position) {
            explain = explain.param(value);
        }
        String planJson = explain.param(PAGE_SIZE + 1).query(String.class).single();

        List<JsonNode> nodes = new ArrayList<>();
        collect(JsonMapper.builder().build().readTree(planJson).get(0).get("Plan"), nodes);
        List<String> nodeTypes = nodes.stream().map(n -> n.get("Node Type").asString()).toList();

        assertThat(nodes.stream().map(n -> n.path("Index Name").asString("")))
                .as("plan nodes: %s\n%s", nodeTypes, planJson)
                .contains(KEYSET_INDEX);
        assertThat(nodeTypes).as("no sort node in %s", planJson).noneMatch(type -> type.contains("Sort"));
    }

    private static void collect(JsonNode plan, List<JsonNode> into) {
        into.add(plan);
        plan.path("Plans").forEach(child -> collect(child, into));
    }
}
