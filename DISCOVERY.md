# Discovery, Flick Pick and catalog TV Mix

## Advanced Discovery

Choose **In your own words**, type or dictate a request, then choose **Ask Gemini**. The result replaces the filter draft. Review and edit it, show matching titles, send it to Flick Pick or save the query using the existing controls. The app checks dates, ratings, runtime, media type and available genre IDs before applying a response. Shorter reduces the runtime ceiling by 15 minutes (starting from 120). Newer and Top rated change the sort order.

## Flick Pick

In **From a list**, choose a movie list and **Pick for my mood**. ReSeq samples up to 24 candidates. For an addon or collection it reads at most two source pages. It checks watched identifiers and the selected regional age limit before submitting candidates. Gemini receives the question, titles, release information, genres and brief descriptions with temporary numeric indices. ReSeq discards indices outside the sample and duplicate answers. Another pick advances through the in-memory results. Playback uses the selected item's original identity.

## Catalog TV Mix

Open the full catalog row, or show series results in Advanced Discovery. **Play as TV Mix** uses the shows already loaded on that screen. Load more first to broaden the pool. **Start mix** opens the normal episode preview. **Refine with Gemini** optionally selects matching shows from up to 24 candidates before opening it.

The active TV Mix coordinator holds this collection for one profile and one session. The addon owns its source list. The app writes no generated list to the mix store, Home or backup. Individual selections use the existing playback session, continuation, source-failure handling and episode resolution. A profile change, leaving the mix flow or process death discards the collection. Reopen the source row to start a new mix.

## Gemini key and costs

Settings > Content Discovery and Sports Hub use the same protected profile credential and its existing backup identity. Discovery issues a single cancellable, ungrounded Gemini request per explicit submission. Browsing, paginating, playing an episode and advancing through already-ranked movies incur no Gemini requests. A missing key opens key setup. A failed request leaves the manual controls available. Existing optional Sports operations retain their own usage and backoff rules.
