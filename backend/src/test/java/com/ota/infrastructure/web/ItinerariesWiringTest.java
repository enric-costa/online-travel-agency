package com.ota.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.util.ReflectionTestUtils;

import com.ota.domain.PagedFlightSearcher;

@SpringBootTest
class ItinerariesWiringTest {

    @Autowired
    private ItinerariesController controller;

    @Autowired
    private PagedFlightSearcher flightSearcher;

    @Autowired
    private org.springframework.context.ApplicationContext context;

    @Test
    void controllerBeanExists() {
        Map<String, ItinerariesController> beans = context.getBeansOfType(ItinerariesController.class);
        assertThat(beans).hasSize(1);
    }

    @Test
    void controllerUsesThePagedSearcherBean() {
        assertThat(ReflectionTestUtils.getField(controller, "flightSearcher")).isSameAs(flightSearcher);
    }

    @Test
    void controllerDependsOnTheDomainUseCaseType() throws NoSuchFieldException {
        Field field = ItinerariesController.class.getDeclaredField("flightSearcher");
        assertThat(field.getType()).isEqualTo(PagedFlightSearcher.class);
    }
}
