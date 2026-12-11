# Discovery, Flick Pick and catalog TV Mix

## Advanced Discovery

Choose **In your own words** and type or dictate the kind of film or TV series you want. Your selected AI provider receives the original request and recommends titles with a reason for each. ReSeq checks each title and release year against TMDB before showing it. For broad prompts the app requests 25–40 recommendations. It can include an exceptionally strong match outside a requested time window and explain the difference on its card.

For example, **blockbuster bingeworthy TV series from the past ten years** asks for popular, compelling series. **Hollywood rom coms from the last twenty years** asks for films. Both leave the filters clear. Set a date, genre, rating or other filter and choose **Show results** to narrow those same recommendations. A date you enter yourself is a firm cutoff. Removing a filter restores eligible titles from the original list. **Reset** returns to ordinary catalog discovery. Saved discoveries retain the recommendations and their reasons.

## Flick Pick

Choose **Discover → Pick for my mood** and describe the film you want. Your selected AI provider ranks 10 to 25 films by fit in one request, with a short reason for each. Narrow prompts can return fewer. ReSeq verifies the titles and release years in TMDB, applies the active watched and age rules, and picks one eligible film at random, favouring stronger matches. Enable **Include watched movies** in the mood prompt to find favourites again. **Back to list** shows the eligible matches in ranked order. **Details** opens the selected movie from either view. **Reset** clears the mood search and results as well as the filters.

In **From a list**, your AI provider considers every eligible movie in the selected list and ranks the matches. Flick Pick opens one using the same weighted draw. One request contains the eligible titles and years. If the list is too large to send together, Flick Pick asks you to choose a smaller list. The active watched and age rules also apply when playing a result.


## Catalog TV Mix

On Home, hold OK on a poster in a series row and choose **Play as TV Mix**. This uses the loaded shows from that row. The same action appears in its **See All** view, inside a collection and on series results in Advanced Discovery. **Play as TV Mix** uses the shows already loaded on that screen. Load more first to broaden the pool. **Start mix** opens the episode preview. Select **Mix mode** there to choose **Shuffle (all episodes)**, **Shuffle (unwatched only)** or **In order**. In order shuffles shows and follows each show’s episode sequence. Changing mode redraws the preview for this session. **Refine with AI** optionally selects matching shows from up to 24 candidates before opening it.

The active TV Mix coordinator holds this collection for one profile and one session. The addon owns its source list. The app writes no generated list to the mix store, Home or backup. Individual selections use the existing playback session, continuation, source-failure handling and episode resolution. A profile change, leaving the mix flow or process death discards the collection. Reopen the source row to start a new mix.

## AI providers and API keys

In **Settings → Content Discovery → AI provider and key**, choose Gemini, Claude, OpenAI GPT, or Grok. Enter an API key from that provider and select **Use**. Each profile can keep a key for each provider and switch between saved keys. Existing Gemini keys work automatically. API billing is separate from consumer chat subscriptions.

Advanced Discovery and catalog mood picks also use the profile’s TMDB key to verify suggested titles. Picking from an existing list or refining a TV Mix only needs the selected AI provider. Browsing or advancing through the results uses no additional AI requests.

Sports Hub uses the same provider. Guide matching sends fixture and programme text. Missing-event verification and manual coverage lookups also call the provider’s web search and require cited sources. Provider API and search charges may apply. Sports request limits apply across providers. Claude, OpenAI and Grok keys and the provider choice stay on this device. Gemini retains its existing backup settings.
