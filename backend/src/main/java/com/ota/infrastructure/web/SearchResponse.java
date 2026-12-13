package com.ota.infrastructure.web;

import com.ota.domain.PageAnchor;
import com.ota.domain.SearchPage;
import java.util.List;
import java.util.Optional;

/**
 * Body of a successful search: the offers of one page, one status per provider in domain order, and the
 * paging information. There is no total count. The cursor fields are always present, null when absent.
 */
public record SearchResponse(List<OfferDto> offers, List<ProviderStatusDto> providers, PageInfo page) {

    /** Size of the page and the opaque cursors to its neighbours. */
    public record PageInfo(int size, String nextCursor, String previousCursor) {
    }

    public static SearchResponse from(SearchPage page, CursorCodec codec) {
        List<OfferDto> offers = page.offers().stream().map(OfferDto::from).toList();
        return new SearchResponse(
                offers,
                page.outcomes().stream().map(ProviderStatusDto::from).toList(),
                new PageInfo(offers.size(), encode(page.next(), codec), encode(page.previous(), codec)));
    }

    private static String encode(Optional<PageAnchor> anchor, CursorCodec codec) {
        return anchor.map(codec::encode).orElse(null);
    }
}
