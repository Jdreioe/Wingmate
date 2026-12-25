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
30 minutes counts as `repeated`. Every number except `spoken` and `repeated` is calculated from recorded Messages only.
A period when recording was turned off again is not filled in, so no Message is counted twice.

## When a Message starts and ends

Timing starts at the first insertion and restarts when the Message is spoken or emptied.

| `outcome` | Meaning |
| --- | --- |
| `spoken` | The Communicator asked Wingmate to speak the whole Message. |
| `deleted` | The Message was emptied without being spoken. `text` is the longest text it reached. |
| `spoken_in_parts` | The Message was emptied after its Buttons were spoken as they were selected. |

Removing text after speaking is not a deletion, and neither is removing a single stray character.
Emptying a Message when more than half of its text had already been spoken is not a deletion either.
A Message restored at launch has no known start, so it is recorded without timing.
Speaking an unchanged Message again has `repeated: true` and is left out of rates and times.

## File format

The export is JSON with `format: "wingmate-stats"`, `version: 2`, `exportedAt`, a `summary` of
everything recorded, and `sessions`. A session ends after 30 minutes without a Message. Session
times are ISO 8601 in UTC; times inside a Message are epoch milliseconds. Values that are not known
are left out.

| Summary field | Meaning |
| --- | --- |
| `spoken`, `spokenFromHistory` | Spoken Messages, and how many of them come from History. |
| `deleted` | Emptied without being spoken, except for `restarted`. |
| `restarted` | Emptied without being spoken, with a new Message begun within 5 seconds. |
| `deletedWordsPercent` | Words in deleted and restarted Messages as a share of all composed words. |
| `repeated` | Times an unchanged Message was spoken again. Left out of everything else. |
| `medianComposeMillis`, `averageWords` | Of recorded spoken Messages. |
| `medianFinishedMillis` | Of `finishedMillis` for Messages spoken as a whole. |
| `wordsPerMinute` | `addedWords` per minute of `typingMillis`, for spoken Messages with more than one change. |

Version 1 had `deletedPercent`, a share of Messages, instead of `deletedWordsPercent`. Its `deleted`
included restarts, its `averageWords` included History, and its `wordsPerMinute` used `activeMillis`.

| Message field | Meaning |
| --- | --- |
| `composeMillis` | First insertion to the end, without time spent as the Held message. |
| `activeMillis` | The same, with each pause counted as at most 60 seconds. |
| `typingMillis` | `activeMillis` until the last change instead of the end. Used for words per minute. Missing from Messages recorded before it was added. |
| `finishedMillis` | From the last change to the end, without time spent as the Held message. Missing like `typingMillis`. |
| `text` | Present only when text was saved and included in the export. |
| `words`, `characters` | Size of the Message. |
| `addedWords` | Words gained while composing. Lower than `words` when a spoken Message was extended. |
| `insertedCharacters`, `removedCharacters`, `edits` | How much the Message was changed along the way. |
| `writing` | What helped or held up the writing. See below. |
| `typedParts`, `phraseParts`, `buttonParts` | Where the content came from. |
| `language` | The primary language at the time. |
| `fromHistory` | Taken from History, from before recording began. |

### `writing`

Counts only, never text. Missing from Messages recorded before it was added. The page does not show it.

The system keyboard does not say whether a word was typed or picked, so its changes are read from
their size and place. A change that adds fewer than 3 characters counts as key presses, because two
quick ones can arrive together. Phrases and ordinary Buttons are not counted here.

| Field | Meaning |
| --- | --- |
| `completedWords` | The rest of a begun word arrived at once: a picked suggestion. |
| `wholeWords` | A whole word arrived at once: a next-word suggestion or swipe typing. These look the same. |
| `replacements` | Text was swapped at once: autocorrect, or a suggestion with another spelling. |
| `bulkWords` | Words that arrived several at a time: dictation or paste. |
| `predictionButtons` | Prediction Buttons selected on a Screen. This one is exact. |
| `savedCharacters` | Characters added by `completedWords` and `predictionButtons` beyond one selection each. |
| `longPauses`, `longPauseMillis` | Pauses of at least 3 seconds between changes, and their full length together. |
