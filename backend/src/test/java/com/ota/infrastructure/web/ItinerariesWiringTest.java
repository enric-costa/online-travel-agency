package com.ota.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.util.ReflectionTestUtils;

import com.ota.domain.FlightSearcher;
import com.ota.domain.SearchFlights;

@SpringBootTest
class ItinerariesWiringTest {

    @Autowired
    private ItinerariesController controller;

    @Autowired
    private SearchFlights searchFlights;

    @Autowired
    private org.springframework.context.ApplicationContext context;

    @Test
    void controllerBeanExists() {
        Map<String, ItinerariesController> beans = context.getBeansOfType(ItinerariesController.class);
        assertThat(beans).hasSize(1);
    }

    @Test
    void controllerUsesTheSearchFlightsBean() {
        assertThat(ReflectionTestUtils.getField(controller, "flightSearcher")).isSameAs(searchFlights);
    }

    @Test
    void controllerDependsOnTheDomainUseCaseType() throws NoSuchFieldException {
        Field field = ItinerariesController.class.getDeclaredField("flightSearcher");
        assertThat(field.getType()).isEqualTo(FlightSearcher.class);
    }
}
