# Local predictions

Prediction Buttons in Screens use one `LocalTextPredictionService` per application
process on Android and iOS. Typing on those platforms has no prediction bar, because
the on-screen keyboard brings its own suggestions (#410).

Callers observe `TextPredictionService.predictions(text, maxWords, maxLetters)`.
The first observation starts loading. All observers share that work, and closing
one screen does not cancel loading for another. Changing the input cancels the
old observation; changing the primary language cancels the old model load.
Observers receive only the bundled sentences' suggestions (empty for other languages)
while a replacement loads, and new results
when it is ready, without requiring another keystroke.

The service combines the language dictionary, a small set of everyday sentences
bundled for Danish, English and German (`OfflineLanguageSeedCorpus`), and visible,
persisted History. The sentences suggest a next word on a new installation without
internet; what the Communicator says weighs more.
Dictionary downloads are cached by the existing loader and have a 15-second
loading budget. A failed dictionary load falls back to local History; a failed
History read still allows dictionary predictions. `refresh()` runs after successful speech, History import, and backup restoration.
It adds new Messages to the current model, so suggestions stay available while the
Communicator speaks. If a Message was removed, it rebuilds the model from current
data, so removed History is not retained. If the dictionary is still missing, it
retries that load while the current model stays in use.
Prediction loading and rebuilding run outside the speech queue. Unspoken phrase
insertion and saving a Phrase do not train the model.

The n-gram engine ranks candidate words using the previous two words, the
previous word, and vocabulary frequency. Both suggestion rows share these
scores. Letters are ranked by adding the scores of candidates sharing the next
letter, before limiting the visible word suggestions. After a space this gives
initial letters for likely next words. When no known word completes the input,
letter n-grams provide a fallback for unfamiliar words.

This is still a small counting model. It does not include neural inference or a
new prediction-learning setting. The
existing distinction between History and opt-in prediction learning described
in `CONTEXT.md` is not fully implemented by the current settings model.

Focused checks:

```sh
./gradlew :core:data:jvmTest --tests '*PredictionServiceTest' --console=plain
./gradlew :feature:communication:presentation:jvmTest --tests '*QueuedCommunicationSessionTest' --console=plain
```

## Likely next Messages (experiment, #213)

Separate from word predictions, the Android and iOS Typing Screens can show a Likely next
Page of whole Messages. Settings > Privacy enables it while History is visible.
`likelyNextMessages` ranks visible History in memory. It ranks Messages that
followed the last spoken Message within 10 minutes by how often they did, then
falls back to overall frequency. It never suggests the Message just spoken. The
ranking reruns whenever the Typing Screen reloads History, including after
speech, and stores nothing of its own.

While the on-screen keyboard is visible, Typing also shows the first four
suggestions above its existing controls. This row uses the same experimental
setting and History, and tapping a suggestion follows the History Page's
insertion/speech behavior. Suggestions are read-only. The row hides when the
keyboard closes, History is hidden or unavailable, or there are no suggestions.
Returning from Settings reloads History so imports, clearing and restores are
reflected before using the row again.
