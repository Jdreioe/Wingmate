# Stats and the stats export

**Settings > Stats** on Android, iPhone and iPad shows how Messages go from first input to speech.
Recording is off until it is turned on there. The desktop client does not record Stats.

## Privacy and battery

- Stats never leave the device by themselves. They are not sent to Aptabase, are not in a Wingmate
  Backup, and are kept out of Google and Apple device backups. Export is the only way out.
- Restoring a Backup never turns recording on.
- iOS keeps the file unreadable while the device is locked. Android keeps it in the app's private storage.
- **Save the text** can be turned off, which also erases text already recorded.
- Typing only updates counters in memory. One line is appended to a file when a Message ends, and
  the graphs are calculated when the page opens.
- Entries older than a year are deleted.

## Messages from before recording

The page and the export also show Messages spoken before Stats were first recorded. They are read
from History each time and never copied, so they follow History: entries hidden from History are
left out, and turning History off removes them here. They have `fromHistory: true`, no times, and
`outcome: "spoken"`, because History only holds what was spoken and when. The same text again within
30 minutes counts as `repeated`. Deletion share, time and speed are calculated from recorded Messages only.
A period when recording was turned off again is not filled in, so no Message is counted twice.

## When a Message starts and ends

Timing starts at the first insertion and restarts when the Message is spoken or emptied.

| `outcome` | Meaning |
| --- | --- |
| `spoken` | The Communicator asked Wingmate to speak the whole Message. |
| `deleted` | The Message was emptied without being spoken. `text` is the longest text it reached. |
| `spoken_in_parts` | The Message was emptied after its Buttons were spoken as they were selected. |

Removing text after speaking is not a deletion, and neither is removing a single stray character.
A Message restored at launch has no known start, so it is recorded without timing.
Speaking an unchanged Message again has `repeated: true` and is left out of rates and times.

## File format

The export is JSON with `format: "wingmate-stats"`, `version: 1`, `exportedAt`, a `summary` of
everything recorded, and `sessions`. A session ends after 30 minutes without a Message. Session
times are ISO 8601 in UTC; times inside a Message are epoch milliseconds. Values that are not known
are left out.

| Message field | Meaning |
| --- | --- |
| `composeMillis` | First insertion to the end, without time spent as the Held message. |
| `activeMillis` | The same, with each pause counted as at most 60 seconds. Used for words per minute. |
| `text` | Present only when text was saved and included in the export. |
| `words`, `characters` | Size of the Message. |
| `addedWords` | Words gained while composing. Lower than `words` when a spoken Message was extended. |
| `insertedCharacters`, `removedCharacters`, `edits` | How much the Message was changed along the way. |
| `typedParts`, `phraseParts`, `buttonParts` | Where the content came from. |
| `language` | The primary language at the time. |
| `fromHistory` | Taken from History, from before recording began. |
