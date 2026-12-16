package com.nuvio.tv.launcher

import com.nuvio.tv.data.remote.dto.StreamDto
import org.junit.Assert.*
import org.junit.Test

class OfferFiltersTest {
    private fun offer(price: String?, name: String = "Netflix", host: String = "www.netflix.com") =
        requireNotNull(WatchHub.offer(StreamDto(name = name, title = price, externalUrl = "https://$host/title/42")))

    @Test fun filtersAreOptInAndUnknownPricesFailClosed() {
        val strict = OfferFilters(hidePaid = true)
        for (price in listOf("Rent", "Rental", "Buy", "Purchase", "PPV", "Pay per view", "Pay-per-view",
            "Unknown", "Free trial", "Subscription, Rent, Buy", "Free, Rent", null)) {
            assertTrue(OfferFilters().accepts(offer(price)))
            assertFalse(price,strict.accepts(offer(price)))
        }
        for (price in listOf("Free", "Free with ads", "Subscription", "Ad-supported")) {
            assertTrue(price,strict.accepts(offer(price)))
        }
    }

    @Test fun mixedOffersRequireAnExplicitExceptionWhenPaidOptionsAreHidden() {
        val filter = OfferFilters(hidePaid = true,allowMixed = true)
        assertTrue(filter.accepts(offer("Subscription, Rent, Buy")))
        assertFalse(filter.accepts(offer("Rent, Buy")))
        assertFalse(filter.accepts(offer("PPV")))
        assertFalse(filter.accepts(offer(null)))
    }

    @Test fun selectedServicesRequireSubscriptionAvailabilityAndNeverSelectEverythingByDefault() {
        val empty = OfferFilters(onlyMine = true)
        val mine = empty.copy(subscriptions = setOf("Netflix"))
        assertFalse(empty.accepts(offer("Subscription")))
        assertTrue(mine.accepts(offer("Subscription")))
        assertTrue(mine.accepts(offer("Subscription","Netflix Standard with Ads")))
        assertFalse(mine.accepts(offer("Subscription","Stan","stan.com.au")))
        assertFalse(mine.accepts(offer("Subscription","Unknown","unknown.test")))
        assertFalse(mine.accepts(offer("Rent")))
        assertFalse(mine.accepts(offer("Free")))
        assertFalse(mine.accepts(offer(null)))
        assertFalse(mine.copy(hidePaid = true).accepts(offer("Subscription, Buy")))
        assertTrue(mine.copy(hidePaid = true,allowMixed = true).accepts(offer("Subscription, Buy")))
    }

    @Test fun aPrimeVideoChannelIsAnIndependentSubscription() {
        val base = offer("Subscription", "Amazon Prime Video", "app.primevideo.com")
        val channel = offer("Subscription", "HBO Max Amazon Channel", "app.primevideo.com")
        val direct = offer("Subscription", "HBO Max", "www.hbomax.com")
        val prime = OfferFilters(onlyMine = true,subscriptions = setOf("Prime Video"))
        assertTrue(prime.accepts(base))
        assertFalse(prime.accepts(channel))
        assertFalse(prime.copy(subscriptions = setOf("HBO Max")).accepts(channel))
        val bundled = prime.copy(subscriptions = setOf("HBO Max Amazon Channel"))
        assertTrue(bundled.accepts(channel))
        assertFalse(bundled.accepts(base))
        assertFalse(bundled.accepts(direct))
    }

    @Test fun filtersPreserveDirectStreamsAndInAppNavigation() {
        val filters = OfferFilters(hidePaid = true,onlyMine = true)
        val source = offer("Rent")
        assertTrue(filters.accepts(source.copy(url = "https://example.test/movie.mp4",externalUrl = null)))
        assertTrue(filters.accepts(source.copy(externalUrl = "nuvio://details/movie/tt0133093")))
        assertTrue(filters.accepts(source.copy(queueProviderId = "other", title = null,
            externalUrl = "https://example.test/info")))
        assertFalse(filters.accepts(source.copy(queueProviderId = WatchHub.ID)))
    }

    @Test fun cachedSearchSeparatesSettingsAndDoesNotDependOnSelectionOrder() {
        val first = OfferFilters(onlyMine = true,subscriptions = setOf("Disney+", "Stan"))
        assertEquals(first.cacheKey(),first.copy(subscriptions = setOf("Stan","Disney+")).cacheKey())
        assertNotEquals(first.cacheKey(),first.copy(subscriptions = setOf("Stan")).cacheKey())
        assertNotEquals(first.cacheKey(),first.copy(onlyMine = false).cacheKey())
        assertNotEquals(first.cacheKey(),first.copy(hidePaid = true).cacheKey())
        assertNotEquals(first.cacheKey(),first.copy(allowMixed = true).cacheKey())
    }
}
