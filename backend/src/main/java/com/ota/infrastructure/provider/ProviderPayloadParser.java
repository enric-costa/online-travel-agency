package com.ota.infrastructure.provider;

import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderParsingException;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Turns the raw body of one provider's response into common-model offers.
 */
public interface ProviderPayloadParser {

    ProviderId providerId();

    /**
     * Reads the body incrementally and hands each offer to {@code sink} as soon as it is complete, so the
     * body is never held whole. The stream is read to its end but not closed.
     *
     * <p>The sink may already have received offers when a later part of the payload turns out to be invalid;
     * the caller must then discard what it took.
     *
     * @throws ProviderParsingException if any part of the payload cannot be read
     * @throws java.io.UncheckedIOException if reading the stream itself fails
     */
    void parse(InputStream body, Consumer<ProviderOffer> sink);

    /**
     * Parses the whole payload.
     *
     * @return every offer in payload order, or an empty list when the payload holds none
     * @throws ProviderParsingException if any part of the payload cannot be read; no partial result is returned
     */
    default List<ProviderOffer> parse(String payload) {
        byte[] bytes = payload == null ? new byte[0] : payload.getBytes(StandardCharsets.UTF_8);
        List<ProviderOffer> offers = new ArrayList<>();
        parse(new ByteArrayInputStream(bytes), offers::add);
        return List.copyOf(offers);
    }
}
