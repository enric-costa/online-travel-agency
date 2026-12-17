package com.ota.infrastructure.provider;

import java.util.List;

import com.ota.domain.BusinessRule;
import com.ota.domain.FlightProviderPort;
import com.ota.domain.FlightSearch;
import com.ota.domain.ProviderOffer;

/**
 * Decorator of a {@link FlightProviderPort} that passes the offers of the wrapped port through a
 * {@link BusinessRule}. It holds no business logic: the rules live in the domain and this class only
 * decides where in the chain they run. {@code stream} uses the default, so it goes through {@link #search}.
 */
public final class RuleApplyingFlightProvider implements FlightProviderPort {

    private final FlightProviderPort delegate;
    private final BusinessRule rule;

    public RuleApplyingFlightProvider(FlightProviderPort delegate, BusinessRule rule) {
        this.delegate = delegate;
        this.rule = rule;
    }

    @Override
    public List<ProviderOffer> search(FlightSearch search) {
        return rule.apply(delegate.search(search));
    }
}
