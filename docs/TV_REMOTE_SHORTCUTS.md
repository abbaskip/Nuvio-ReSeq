# ReSeq TV remote shortcuts

In tvQuickActions Pro, open **Custom actions → Intents → Add**. Choose **Activity** and give the action a title such as **ReSeq Guide**. Set **Action** to `android.intent.action.VIEW` and **Package** to `io.github.abbaskip.nuvioreseq`. Leave Class, MIME type, categories, extras and flags at their defaults.

Use one of these links for **Data**.

| Destination | Data |
| --- | --- |
| TV guide | `nuvio://livetv` |
| Sports Hub (may prompt you to choose sports on first use) | `nuvio://sports` |
| Calendar (choose Sports to see only sports fixtures) | `nuvio://calendar` |
| Search | `nuvio://search` |
| Movies | `nuvio://movies` |
| Shows | `nuvio://shows` |
| Apps | `nuvio://apps` |

Save the action. Under **Mappings → Add button**, press the remote button, choose **Usual action → Single press → Custom actions** and select the saved intent.

ReSeq opens the section after any required setup or profile unlock. The guide shortcut takes priority over **Start in Full Screen**. Pressing it during full-screen Live TV returns the current channel to the guide when previews are enabled. Pressing it again leaves the guide open. These shortcuts do not change the Home button or require a macro.

See the [tvQuickActions intent fields](https://tvdevinfo.com/tvquickactions/custom/intent/) and [button mapping instructions](https://tvdevinfo.com/tvquickactions/quick-start/).
