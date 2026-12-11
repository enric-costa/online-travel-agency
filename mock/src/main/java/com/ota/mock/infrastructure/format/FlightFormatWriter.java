package com.ota.mock.infrastructure.format;

import com.ota.mock.domain.ProviderOffer;
import java.util.List;

/** Serialises provider offers into one provider's wire format. */
public interface FlightFormatWriter {

    /** The HTTP content type of the payload, for example {@code application/json}. */
    String contentType();

    /** Writes the offers; an empty list produces the format's Empty Payload. */
    String write(List<ProviderOffer> offers);
}
