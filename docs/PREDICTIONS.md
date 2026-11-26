# Local predictions

Android and iOS Typing and Screens workspaces share one `LocalTextPredictionService`
per application process. Predictions are enabled in release builds and controlled by
Settings → Privacy → Word predictions (`predictionsEnabled`).

Callers observe `TextPredictionService.predictions(text, maxWords, maxLetters)`.
The first observation starts loading. All observers share that work, and closing
one screen does not cancel loading for another. Changing the input cancels the
old observation; changing the primary language, prediction-learning setting, or
symbol-assisted setting cancels the old model load. Observers receive empty
suggestions while a replacement loads and new results when it is ready, without
requiring another keystroke.

## Language packs, learning, and symbols

- **Offline language seed corpora:** Built-in conversational seed corpora for English,
  Danish, and German (`OfflineLanguageSeedCorpus`) provide immediate offline bigram and
  trigram next-word predictions even before any History exists or when the remote AOSP
  wordlist cannot be reached.
- **Dictionary:** Cached/downloadable AOSP wordlists (`DictionaryLoader`, 15-second
  budget) extend vocabulary coverage when available.
- **Separated learning toggle:** Local prediction learning
  (`predictionLearningEnabled`, on by default) is separate from History visibility (`historyVisible`).
  Turning learning off immediately rebuilds the model without spoken History.
- **Symbol-assisted predictions:** When `symbolAssistedPredictionsEnabled` is enabled,
  matching symbols from the Communicator's local Phrases and Screen Buttons are
  attached to word suggestions (`PredictionResult.wordSymbols`) and rendered above the
  word chip on both Android and iOS.
- **Abbreviation expansion:** Communicator-defined shortcuts (`AbbreviationEntry`,
  managed in Settings → Abbreviations and included in `.wingmate-backup`) expand on
  word boundaries (space, newline, punctuation) with single-tap Undo.

The n-gram engine ranks candidate words using the previous two words, the previous
word, and vocabulary frequency. Both suggestion rows share these scores. Letters are
ranked by adding the scores of candidates sharing the next letter, before limiting the
visible word suggestions. After a space this gives initial letters for likely next
words. When no known word completes the input, letter n-grams provide a fallback for
unfamiliar words.

Focused checks:

```sh
./gradlew :core:domain:jvmTest --tests '*AbbreviationExpansionTest' --console=plain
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
