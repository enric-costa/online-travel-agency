package com.ota.infrastructure.provider;

import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderParsingException;
import java.util.List;

/**
 * Turns the raw body of one provider's response into common-model offers.
 */
public interface ProviderPayloadParser {

    ProviderId providerId();

    /**
     * Parses the whole payload.
     *
     * @return every offer in payload order, or an empty list when the payload holds none
     * @throws ProviderParsingException if any part of the payload cannot be read; no partial result is returned
     */
    List<ProviderOffer> parse(String payload);
}
