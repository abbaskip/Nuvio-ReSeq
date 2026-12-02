# Discovery, Flick Pick and catalog TV Mix

## Advanced Discovery

Choose **In your own words**, type or dictate a request, then choose **Ask Gemini**. The request runs immediately and fills the editable filters. Change them and choose Show results to run a different search. The app checks dates, ratings, runtime, media type and available genre IDs before applying a response. Shorter reduces the runtime ceiling by 15 minutes (starting from 120). Newer and Top rated change the sort order.

For example, **90s Christmas movies** selects the Christmas keyword and release dates from 1 January 1990 through 31 December 1999. A movie can match even when its title does not mention Christmas. For **Christmas movies set in NYC in the 90s**, Advanced Discover searches for both Christmas and New York City in that release window. When the catalog returns fewer than six results, Gemini can suggest specific titles and years. ReSeq searches TMDB for each suggestion and checks its identity and release date before displaying its cover, synopsis and match reason.

## Flick Pick

Choose **Discover → Pick for my mood** to search the movie catalog. Speak or type a request such as **90s Christmas movies**. The request sets the search filters for this pick. The current profile's watched history and selected age limit also apply. ReSeq checks up to five pages of filtered catalog results for up to 24 eligible movies, then asks Gemini to rank those movies. The match reason appears above a card with the cover, title, release information and synopsis. Choose **Play** or **Another pick**.

In **From a list**, choose a movie list and **Pick for my mood**. ReSeq samples up to 24 candidates. For an addon or collection it reads at most two source pages. It checks watched identifiers and the selected regional age limit before submitting candidates. Gemini receives the question, titles, release information, genres and brief descriptions with temporary numeric indices. ReSeq discards indices outside the sample and duplicate answers. Another pick advances through the in-memory results. Playback uses the selected item's original identity.

## Catalog TV Mix

On Home, hold OK on a poster in a series row and choose **Play as TV Mix**. This uses the loaded shows from that row. The same action appears in its **See All** view, inside a collection and on series results in Advanced Discovery. **Play as TV Mix** uses the shows already loaded on that screen. Load more first to broaden the pool. **Start mix** opens the normal episode preview. **Refine with Gemini** optionally selects matching shows from up to 24 candidates before opening it.

The active TV Mix coordinator holds this collection for one profile and one session. The addon owns its source list. The app writes no generated list to the mix store, Home or backup. Individual selections use the existing playback session, continuation, source-failure handling and episode resolution. A profile change, leaving the mix flow or process death discards the collection. Reopen the source row to start a new mix.

## Gemini key and costs

Settings > Content Discovery and Sports Hub use the same protected profile credential and its existing backup identity. Catalog mood picks can make a request to interpret the search and another to rank eligible movies. If ranking yields no matches, Gemini can suggest titles for catalog verification. Straightforward holiday-and-decade requests resolve their search filters locally. Advanced Discover can also request title suggestions when catalog keywords return few matches. List picks and TV Mix refinement use a single ranking request. Browsing, paginating, playing an episode and advancing through already-ranked movies incur no Gemini requests. A missing key opens key setup. A failed request leaves the manual controls available. Existing optional Sports operations retain their own usage and backoff rules.
