# Discovery, Flick Pick and catalog TV Mix

## Advanced Discovery

Choose **In your own words** and type or dictate the kind of film or TV series you want. Gemini receives the original request and recommends titles with a reason for each. ReSeq checks each title and release year against TMDB before showing it. For broad prompts Gemini aims for 25�40 recommendations. It can include an exceptionally strong match outside a requested time window and explain the difference on its card.

For example, **blockbuster bingeworthy TV series from the past ten years** asks for popular, compelling series. **Hollywood rom coms from the last twenty years** asks for films. Both leave the filters clear. Set a date, genre, rating or other filter and choose **Show results** to narrow those same recommendations. A date you enter yourself is a firm cutoff. Removing a filter restores eligible titles from the original list. **Reset** returns to ordinary catalog discovery. Saved discoveries retain the recommendations and their reasons.

## Flick Pick

Choose **Discover → Pick for my mood** and describe the film you want. Gemini ranks 10 to 25 films by fit in one request, with a short reason for each. Narrow prompts can return fewer. ReSeq verifies the titles and release years in TMDB, applies the active watched and age rules, and picks one eligible film at random, favouring stronger matches. Enable **Include watched movies** in the mood prompt to find favourites again. **Back to list** shows the eligible matches in Gemini's ranked order. **Details** opens the selected movie from either view. **Reset** clears the mood search and results as well as the filters.

In **From a list**, Gemini considers every eligible movie in the selected list and ranks the matches. Flick Pick opens one using the same weighted draw. One request contains the eligible titles and years. If the list is too large to send together, Flick Pick asks you to choose a smaller list. The active watched and age rules also apply when playing a result.


## Catalog TV Mix

On Home, hold OK on a poster in a series row and choose **Play as TV Mix**. This uses the loaded shows from that row. The same action appears in its **See All** view, inside a collection and on series results in Advanced Discovery. **Play as TV Mix** uses the shows already loaded on that screen. Load more first to broaden the pool. **Start mix** opens the episode preview. Select **Mix mode** there to choose **Shuffle (all episodes)**, **Shuffle (unwatched only)** or **In order**. In order shuffles shows and follows each show’s episode sequence. Changing mode redraws the preview for this session. **Refine with Gemini** optionally selects matching shows from up to 24 candidates before opening it.

The active TV Mix coordinator holds this collection for one profile and one session. The addon owns its source list. The app writes no generated list to the mix store, Home or backup. Individual selections use the existing playback session, continuation, source-failure handling and episode resolution. A profile change, leaving the mix flow or process death discards the collection. Reopen the source row to start a new mix.

## API keys and Gemini costs

Advanced Discovery and catalog mood picks require both a Gemini API key for suggestions and a TMDB API key for title lookups. Save both on the active profile. If the TMDB key is missing, choose **Set TMDB API key** in the prompt. Ranking titles from an existing list only needs the Gemini key for ranking.

Settings > Content Discovery and Sports Hub use the same protected profile credential and its existing backup identity. Both Flick Pick modes request their ranked results in one Gemini call. Browsing, paginating, playing an episode and advancing through already-ranked movies incur no Gemini requests. A missing key opens key setup. A failed request leaves the manual controls available. Sports source lookups also use Google Search grounding. Google lists that tool on the paid API tier for Gemini 3.5 Flash-Lite. Manual Sports lookups and background guide matching share a device allowance. When it blocks a lookup, the message gives the reason and the next eligible time. [Gemini pricing](https://aistudio.google.com/docs/pricing#gemini-3.5-flash-lite)
