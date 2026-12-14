package com.ota.infrastructure.web;

import com.ota.domain.PageAnchor;
import com.ota.domain.SearchPage;
import java.util.List;
import java.util.Optional;

/**
 * Body of a successful search: the offers of one page, one status per provider in domain order, and the
 * paging information. The cursor fields are always present, null when absent. {@code total} is the number
 * of offers that match the search and its filters across all pages. It is only sent on a first page and is
 * null on a page reached through a cursor.
 */
public record SearchResponse(List<OfferDto> offers, List<ProviderStatusDto> providers, PageInfo page) {

    /**
     * Size of the page, the opaque cursors to its neighbours, and whether the page comes from an expired
     * result set served because every provider failed.
     */
    public record PageInfo(int size, String nextCursor, String previousCursor, boolean stale, Long total) {
        public PageInfo(int size, String nextCursor, String previousCursor, boolean stale) {
            this(size, nextCursor, previousCursor, stale, null);
        }
    }

    public static SearchResponse from(SearchPage page, CursorCodec codec) {
        List<OfferDto> offers = page.offers().stream().map(OfferDto::from).toList();
        return new SearchResponse(
                offers,
                page.outcomes().stream().map(ProviderStatusDto::from).toList(),
                new PageInfo(offers.size(), encode(page.next(), codec), encode(page.previous(), codec),
                        page.stale(), page.total().isPresent() ? page.total().getAsLong() : null));
    }

    private static String encode(Optional<PageAnchor> anchor, CursorCodec codec) {
        return anchor.map(codec::encode).orElse(null);
    }
}
