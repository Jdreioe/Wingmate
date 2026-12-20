# Importing unprotected Gridsets

For [#411](https://github.com/Jdreioe/Wingmate/issues/411), I recommend a local importer in shared Kotlin for user-created, unprotected `.gridset` files. Keep OBF/OBZ as the editable format. First check whether real Grid exports retain enough information to reproduce a useful Screen. The repository has [tests for Wingmate’s own exports](../shared/src/commonTest/kotlin/GridsetExporterTest.kt) but no independent Grid fixtures. Support for native Grid exports is unverified.

## Why import on the device?

Staying with OBF/OBZ alone avoids maintaining another format. It leaves Supporters who have custom Grid Pages to rebuild them or find a converter. A separate converter could validate the mapping on a PC, but it adds a transfer step and still needs the same XML, media and action handling.

An in-app importer lets the Supporter review missing symbols and fix the Screen where it will be used. The existing [document reader](../core/data/src/commonMain/kotlin/io/github/jdreioe/wingmate/infrastructure/DocxSpeechText.kt) shows how to stream XML and reject document type declarations. [BoardImportService](../core/data/src/commonMain/kotlin/io/github/jdreioe/wingmate/infrastructure/BoardImportService.kt) already validates links, saves media and rolls back failed imports. The extra work includes a local Screen file picker on iOS and showing import warnings on both platforms. Android currently opens the imported Screen without showing the warnings.

## What to preserve

Use the [exporter](../shared/src/commonMain/kotlin/io/github/jdreioe/wingmate/application/GridsetExporter.kt) as a starting point for the mapping. Check the following assumptions on user-authored files exported directly from Grid 3 and Grid for iPad.

- Reconstruct the start Page, language, Cell positions and spans, hidden state and navigation. Check folder names, accented characters, inherited styles and how a Message bar occupies grid rows.
- Keep visible labels separate from text inserted or spoken. Test ordered commands, return navigation, delete-word versus delete-letter, and spelling Pages. Never silently change what a Button says, deletes or opens. Flag unsupported actions for review and leave them inactive.
- Import embedded user images and playable recordings. Keep usable text when a symbol is unavailable. Never retrieve or redistribute proprietary libraries. Show a localized, screen-reader-accessible summary grouped by Page, with a way to locate affected Buttons and assign open symbols.
- Check whether dynamic content leaves essential Pages empty. If it does, show the limitation before saving and restrict initial support to static layouts that work independently.

## Verification before release

1. Compare independent synthetic fixtures with their original Pages offline. Check navigation and the composed and spoken Message, including merged Cells, a non-ASCII Page name, missing symbols and a recording. Also round-trip a Wingmate export.
2. Reject `.gridsetx`, encrypted entries and unrecognized structures. Bound file size before reading into memory, apply [archive limits](../core/data/src/commonMain/kotlin/io/github/jdreioe/wingmate/infrastructure/BoardImportResult.kt) to XML and media, and reject unsafe or colliding paths after normalizing separators. Disable external XML resources. Assert zero network requests.
3. Cancel a media import and simulate a failed save. Verify that neither leaves partial files or changes an existing Screen. Keep labels, paths, recordings and communication content out of logs.
4. With TalkBack and VoiceOver, open a file, inspect warnings, replace an unavailable symbol, and compose and speak from the imported Screen.
