package com.ota.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.CachedFlightSearch;
import com.ota.domain.ResultStore;
import com.ota.domain.SingleFlight;
import com.ota.domain.UnpagedFlightSearch;
import com.ota.infrastructure.store.ExpiredResultSetCleanup;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

/** With the store disabled there is no single flight and no stale lookup (requirement 7.5). */
@SpringBootTest(properties = "result-store.enabled=false")
class ResultStoreDisabledNoFlightTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void noFlightNoStoreAndNoCleanupBeansExist() {
        assertThat(context.getBeansOfType(SingleFlight.class)).isEmpty();
        assertThat(context.getBeansOfType(CachedFlightSearch.class)).isEmpty();
        assertThat(context.getBeansOfType(ResultStore.class)).isEmpty();
        assertThat(context.getBeansOfType(ExpiredResultSetCleanup.class)).isEmpty();
    }

    @Test
    void theUnpagedAdapterHoldsNoFlightAndNoStore() {
        assertThat(Arrays.stream(UnpagedFlightSearch.class.getDeclaredFields())
                .filter(field -> !Modifier.isStatic(field.getModifiers()))
                .map(field -> field.getType()))
                .noneMatch(type -> type == SingleFlight.class || type == ResultStore.class);
    }
}
