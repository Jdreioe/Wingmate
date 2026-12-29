#pragma once

#include "AudioSpeechEngine.h"
#include "ButtonPreviews.h"
#include "CoreBridge.h"

#include <QElapsedTimer>
#include <QJsonArray>
#include <QElapsedTimer>
#include <QJsonObject>
#include <QObject>
#include <QSet>
#include <QString>
#include <QStringList>
#include <QThreadPool>
#include <QTimer>
#include <QVariantList>
#include <QVariantMap>
#include <functional>
#include <memory>

class QKeyEvent;

class WingmateController : public QObject {
    Q_OBJECT

    Q_PROPERTY(bool exportingAudio READ exportingAudio NOTIFY exportingAudioChanged)
    Q_PROPERTY(ButtonPreviews* previews READ previews CONSTANT)
    Q_PROPERTY(QVariantMap session READ session NOTIFY sessionChanged)
    Q_PROPERTY(QVariantMap settings READ settings NOTIFY settingsChanged)
    Q_PROPERTY(QVariantMap typing READ typing NOTIFY typingChanged)
    Q_PROPERTY(bool editingScreen READ editingScreen NOTIFY screenEditChanged)
    Q_PROPERTY(bool canUndoScreenEdit READ canUndoScreenEdit NOTIFY screenEditChanged)
    Q_PROPERTY(bool changingScreenEdit READ changingScreenEdit NOTIFY screenEditChanged)
    Q_PROPERTY(bool folderPaused MEMBER m_folderPaused NOTIFY folderPausedChanged)
    Q_PROPERTY(QVariantList cloudDrives MEMBER m_cloudDrives NOTIFY folderSyncChanged)
    Q_PROPERTY(bool syncConnected READ syncConnected NOTIFY folderSyncChanged)
    Q_PROPERTY(bool authorizingDrive MEMBER m_authorizingDrive NOTIFY folderSyncChanged)
    Q_PROPERTY(QVariantList syncConflicts MEMBER m_syncConflicts NOTIFY folderSyncChanged)
    Q_PROPERTY(QString folderStatus READ folderStatus NOTIFY folderSyncChanged)
    Q_PROPERTY(bool folderConnected READ folderConnected NOTIFY folderSyncChanged)
    Q_PROPERTY(bool folderSyncing READ folderSyncing NOTIFY folderSyncChanged)
    Q_PROPERTY(QVariantList screens READ screens NOTIFY screensChanged)
    Q_PROPERTY(QVariantMap activeBoardSnapshot READ activeBoardSnapshot NOTIFY activeBoardChanged)
    Q_PROPERTY(QString activeScreenId READ activeScreenId NOTIFY activeBoardChanged)
    Q_PROPERTY(QString activeBoardId READ activeBoardId NOTIFY activeBoardChanged)
    Q_PROPERTY(QStringList boardStack READ boardStack NOTIFY activeBoardChanged)
    Q_PROPERTY(bool canStayOnCurrentPage READ canStayOnCurrentPage NOTIFY pageStayChanged)
    Q_PROPERTY(bool stayOnCurrentPage READ stayOnCurrentPage NOTIFY pageStayChanged)
    Q_PROPERTY(QVariantList voices READ voices NOTIFY voicesChanged)
    Q_PROPERTY(QVariantMap selectedVoice READ selectedVoice NOTIFY voicesChanged)
    /** Backup voices for cloud speech, one entry per language in use: language, selected ("" is the default) and voices. */
    Q_PROPERTY(QVariantList backupVoices READ backupVoices NOTIFY backupVoicesChanged)
    Q_PROPERTY(QVariantMap speechConfigs READ speechConfigs NOTIFY speechConfigsChanged)
    /** Generated speech storage: usedBytes, usedText, fileCount and limit (off, 100mb, 500mb, 1gb). Empty until loaded. */
    Q_PROPERTY(QVariantMap speechCache READ speechCache NOTIFY speechCacheChanged)
    Q_PROPERTY(QVariantMap elevenLabsUsage READ elevenLabsUsage NOTIFY elevenLabsUsageChanged)
    Q_PROPERTY(QVariantList elevenLabsPreviews READ elevenLabsPreviews NOTIFY elevenLabsPreviewsChanged)
    Q_PROPERTY(QVariantList pronunciations READ pronunciations NOTIFY pronunciationsChanged)
    Q_PROPERTY(QVariantMap editingAccess READ editingAccess NOTIFY editingAccessChanged)
    Q_PROPERTY(QVariantMap predictions READ predictions NOTIFY predictionsChanged)
    Q_PROPERTY(QVariantMap pictogramDownload MEMBER m_pictogramDownload NOTIFY pictogramDownloadChanged)
    Q_PROPERTY(QVariantList symbolResults READ symbolResults NOTIFY symbolResultsChanged)
    Q_PROPERTY(QString symbolSearchStatus READ symbolSearchStatus NOTIFY symbolResultsChanged)
    Q_PROPERTY(QVariantList wordFinderResults READ wordFinderResults NOTIFY wordFinderResultsChanged)
    Q_PROPERTY(QVariantList starterCatalog READ starterCatalog NOTIFY starterCatalogChanged)
    Q_PROPERTY(QVariantMap starterPreview READ starterPreview NOTIFY starterPreviewChanged)
    Q_PROPERTY(QVariantList speechImportPreview READ speechImportPreview NOTIFY speechImportPreviewChanged)
    Q_PROPERTY(QStringList recentFiles READ recentFiles NOTIFY screensChanged)
    Q_PROPERTY(bool speechAvailable READ speechAvailable CONSTANT)
    Q_PROPERTY(bool callAudioAvailable READ callAudioAvailable CONSTANT)
    Q_PROPERTY(bool plasmaAvailable READ plasmaAvailable CONSTANT)
    Q_PROPERTY(bool callAudioEnabled READ callAudioEnabled NOTIFY callAudioChanged)
    Q_PROPERTY(bool callAudioBusy READ callAudioBusy NOTIFY callAudioChanged)
    Q_PROPERTY(QString callAudioStatus READ callAudioStatus NOTIFY callAudioChanged)
    Q_PROPERTY(bool callMixRealMic READ callMixRealMic NOTIFY callAudioChanged)
    Q_PROPERTY(QString callRealMicSource READ callRealMicSource NOTIFY callAudioChanged)
    Q_PROPERTY(QVariantList availableMicrophones READ availableMicrophones NOTIFY availableMicrophonesChanged)
    Q_PROPERTY(bool krunnerInstalled READ krunnerInstalled NOTIFY desktopIntegrationChanged)
    Q_PROPERTY(bool krunnerIncludeHistory READ krunnerIncludeHistory NOTIFY krunnerIncludeHistoryChanged)
    // Opt-in local usage record: enabled, eventCount (null when unreadable), folder, writeFailed.
    Q_PROPERTY(QVariantMap usageLog READ usageLog NOTIFY usageLogChanged)
    Q_PROPERTY(bool hideToTrayOnClose READ hideToTrayOnClose NOTIFY hideToTrayOnCloseChanged)
    Q_PROPERTY(bool auditoryScanningEnabled READ auditoryScanningEnabled NOTIFY auditoryScanningEnabledChanged)
    Q_PROPERTY(bool dbusExternalControlEnabled READ dbusExternalControlEnabled NOTIFY dbusExternalControlEnabledChanged)
    Q_PROPERTY(bool quitting READ quitting NOTIFY quittingChanged)
    Q_PROPERTY(bool coreAvailable READ coreAvailable NOTIFY bootstrappedChanged)
    Q_PROPERTY(QString normalizedScanSelectKey READ normalizedScanSelectKey NOTIFY settingsChanged)
    Q_PROPERTY(QString accessSelectKey READ accessSelectKey NOTIFY settingsChanged)
    Q_PROPERTY(QString accessRestKey READ accessRestKey NOTIFY settingsChanged)
    Q_PROPERTY(bool accessPaused READ accessPaused NOTIFY accessPausedChanged)
    Q_PROPERTY(bool accessResumeHoldActive READ accessResumeHoldActive NOTIFY accessResumeHoldActiveChanged)
    Q_PROPERTY(int accessResumeHoldMillis READ accessResumeHoldMillis CONSTANT)
    Q_PROPERTY(QString partnerOverrideText READ partnerOverrideText NOTIFY partnerOverrideTextChanged)
    Q_PROPERTY(bool busy READ busy NOTIFY busyChanged)
    Q_PROPERTY(bool preloadFailed READ preloadFailed NOTIFY preloadFailedChanged)
    Q_PROPERTY(bool bootstrapped READ bootstrapped NOTIFY bootstrappedChanged)
    Q_PROPERTY(bool symbolSearchBusy READ symbolSearchBusy NOTIFY symbolSearchBusyChanged)
    Q_PROPERTY(QString statusBanner READ statusBanner NOTIFY statusBannerChanged)
    Q_PROPERTY(bool statusIsError READ statusIsError NOTIFY statusBannerChanged)
    Q_PROPERTY(bool canUndoClear READ canUndoClear NOTIFY canUndoClearChanged)
    // Latest Phrase deletion offered for Undo: "none", "ready", "restoring" or "failed".
    Q_PROPERTY(QString phraseUndoState READ phraseUndoState NOTIFY phraseUndoChanged)
    Q_PROPERTY(QString deletedPhraseText READ deletedPhraseText NOTIFY phraseUndoChanged)
    Q_PROPERTY(QString corruptStoragePath READ corruptStoragePath NOTIFY corruptStoragePathChanged)
    Q_PROPERTY(QVariantList availableScreens READ availableScreens NOTIFY availableScreensChanged)

public:
    WingmateController(const QString& dataDir, QObject* parent = nullptr, bool isPrimaryInstance = false);
    ~WingmateController() override;

    ButtonPreviews* previews() { return &m_previews; }
    QVariantMap session() const { return m_session; }
    QVariantMap settings() const { return m_settings; }
    QVariantMap typing() const { return m_typing; }
    bool editingScreen() const { return m_editState != EditState::Idle; }
    bool changingScreenEdit() const { return m_editState == EditState::Transition; }
    bool canUndoScreenEdit() const { return m_canUndoScreenEdit; }
    QString folderStatus() const { return m_folderStatus; }
    bool syncConnected() const;
    bool folderConnected() const { return m_folderConnected; }
    bool folderSyncing() const { return m_folderSyncing; }
    QVariantList screens() const { return m_screens; }
    QVariantMap activeBoardSnapshot() const { return m_activeBoardSnapshot; }
    QString activeScreenId() const { return m_activeScreenId; }
    QString activeBoardId() const { return m_activeBoardId; }
    QStringList boardStack() const { return m_boardStack; }
    /** Whether a selection on the active Page would navigate away, so Stay Here is offered. */
    bool canStayOnCurrentPage() const { return m_canStayOnCurrentPage; }
    /** The Communicator's temporary Stay Here choice for this visit to the active Page. */
    bool stayOnCurrentPage() const { return !m_stayPageId.isEmpty() && m_stayPageId == m_activeBoardId; }
    QVariantList voices() const { return m_voices; }
    QVariantList backupVoices() const { return m_backupVoices; }
    QVariantMap selectedVoice() const { return m_selectedVoice; }
    QVariantMap speechConfigs() const { return m_speechConfigs; }
    QVariantMap speechCache() const { return m_speechCache; }
    QVariantMap elevenLabsUsage() const { return m_elevenLabsUsage; }
    QVariantList elevenLabsPreviews() const { return m_elevenLabsPreviews; }
    QVariantList pronunciations() const { return m_pronunciations; }
    QVariantMap editingAccess() const { return m_editingAccess; }
    QVariantMap predictions() const { return m_predictions; }
    QVariantList symbolResults() const { return m_symbolResults; }
    QString symbolSearchStatus() const { return m_symbolSearchStatus; }
    QVariantList wordFinderResults() const { return m_wordFinderResults; }
    QVariantList starterCatalog() const { return m_starterCatalog; }
    QVariantMap starterPreview() const { return m_starterPreview; }
    QVariantList speechImportPreview() const { return m_speechImportPreview; }
    QStringList recentFiles() const { return m_recentFiles; }
    bool speechAvailable() const { return m_speechAvailable; }
    bool callAudioAvailable() const { return m_callAudioAvailable; }
    bool plasmaAvailable() const;
    bool callAudioEnabled() const { return m_audio.callAudioEnabled(); }
    bool callAudioBusy() const { return m_callAudioBusy; }
    QString callAudioStatus() const { return m_audio.callAudioStatus(); }
    bool callMixRealMic() const { return m_audio.callMixRealMic(); }
    QString callRealMicSource() const { return m_audio.callRealMicSource(); }
    QVariantList availableMicrophones() const { return m_availableMicrophones; }
    bool krunnerInstalled() const { return m_krunnerInstalled; }
    bool krunnerIncludeHistory() const { return m_krunnerIncludeHistory; }
    QVariantMap usageLog() const { return m_usageLog; }
    bool hideToTrayOnClose() const { return m_hideToTrayOnClose; }
    bool auditoryScanningEnabled() const { return m_auditoryScanningEnabled; }
    bool dbusExternalControlEnabled() const { return m_dbusExternalControlEnabled; }
    bool quitting() const { return m_quitting; }
    bool coreAvailable() const { return m_core.isValid(); }
    QString normalizedScanSelectKey() const;
    QString accessSelectKey() const;
    QString accessRestKey() const;
    bool accessPaused() const { return m_accessPaused; }
    bool accessResumeHoldActive() const { return m_accessResumeHoldActive; }
    // Mirrors SELECT_HOLD_RESUME_MILLIS in the shared AccessInputController; used for progress only.
    int accessResumeHoldMillis() const { return 2000; }
    QString partnerOverrideText() const { return m_partnerOverrideText; }
    bool busy() const { return m_busy; }
    bool preloadFailed() const { return m_preloadFailed; }
    Q_INVOKABLE void retryPreload();
    bool bootstrapped() const { return m_bootstrapped; }
    bool symbolSearchBusy() const { return m_symbolSearchBusy; }
    QString statusBanner() const { return m_statusBanner; }
    bool statusIsError() const { return m_statusIsError; }
    bool canUndoClear() const { return !m_lastClearedText.isEmpty(); }
    QString phraseUndoState() const;
    QString deletedPhraseText() const { return m_phraseUndo.text; }
    QString corruptStoragePath() const { return m_corruptStoragePath; }
    QVariantList availableScreens() const;

    Q_INVOKABLE void moveWindowToScreen(QObject* windowObj, int screenIndex);
    Q_INVOKABLE void notifyWindowHiddenToTray();
    Q_INVOKABLE void acknowledgeCorruptStorage();
    Q_INVOKABLE void requestQuit();
    Q_INVOKABLE void announceScanCue(const QString& text);
    Q_INVOKABLE QVariantList buildTypingScanGroups(const QVariantList& pageNavItems, const QVariantList& displayedPhrases, int gridCols, const QVariantList& stripActions = {}) const;
    // Typing Action-strip Buttons the current voice supports, each with a localized label and `enabled`.
    Q_INVOKABLE QVariantList typingStripActions() const;
    // Runs an Action-strip Button's effects in order at the composer selection [start, end).
    Q_INVOKABLE void runTypingAction(const QVariantMap& action, int start, int end);
    Q_INVOKABLE QVariantList buildScreenScanGroups(const QVariantList& fields, const QVariantList& cells, const QVariantMap& snapSettings, int pageCount) const;
    /**
     * Message bar control ids, in display order, for a Screen's resolved settings.
     * Maps the shared `messageBarActions` (`Speak`, `Hold`, `DeleteLast`, `Clear`) to
     * `speak`, `hold`, `deleteLast` and `clear`. An empty list or a hidden Message bar
     * yields no controls; the shared resolver already applied the legacy Speak preference.
     */
    Q_INVOKABLE static QStringList screenMessageBarActions(const QVariantMap& snapSettings);
    /** The Typing workspace's fixed Message bar controls, independent of any Screen. */
    Q_INVOKABLE static QStringList typingMessageBarActions();

    QJsonArray queryKRunnerSync(const QString& query) const;
    void queryKRunnerAsync(const QString& query, std::function<void(const QJsonArray&)> onDone);

    // --- Shared Dwell Latch (prevents runaway dwell repeats & tremor Stop-after-Speak) ---
    Q_INVOKABLE void latchDwell(double sceneX, double sceneY, const QString& targetId = {});
    Q_INVOKABLE bool isDwellAllowed(double sceneX, double sceneY, double moveThreshold, const QString& targetId = {});
    Q_INVOKABLE void releaseDwellTarget(const QString& targetId);
    Q_INVOKABLE void clearDwellLatch();

    // Per-target repeat suppression (shared SelectionDebouncer, `selectionDebounceMillis`).
    // Returns false for a repeat of the same communication target inside the window; callers
    // must then neither give selection feedback nor change the Message. Runs synchronously.
    Q_INVOKABLE QString touchExit(const QString& phase, const QString& targetId);
    Q_INVOKABLE bool acceptSelection(const QString& targetId);

    // --- Rest mode and Select key (shared AccessInputController via the core) ---
    // DwellArea reports hover/focus targets; the Select key activates the current one through
    // accessActivated. Rest pauses dwell and Select until resumed by control, Rest key or a held Select.
    Q_INVOKABLE void setAccessPaused(bool paused);
    Q_INVOKABLE void accessTargetEntered(const QString& targetId);
    Q_INVOKABLE void accessTargetExited(const QString& targetId);
    Q_INVOKABLE void accessTargetFocused(const QString& targetId);
    Q_INVOKABLE void accessTargetBlurred(const QString& targetId);
    // Drops held keys, hover/focus targets and dwell progress, e.g. on window or workspace changes.
    Q_INVOKABLE void resetAccessInput();
    bool eventFilter(QObject* watched, QEvent* event) override;

    // --- Bootstrap & Status ---
    Q_INVOKABLE void bootstrap();
    // workspace: "typing" | "library" | "screen". missing is true when a saved Screen is gone.
    Q_INVOKABLE QVariantMap startupDestination() const;
    Q_INVOKABLE void dismissBanner();

    // --- Message & Communication Session ---
    Q_INVOKABLE void editMessageText(const QString& text);
    Q_INVOKABLE void toggleSecondaryLanguage(int start, int end);
    /** The language's own name for a tag such as "da-DK", or the tag when unknown. */
    Q_INVOKABLE QString languageName(const QString& tag) const;
    Q_INVOKABLE void activatePhrase(const QString& phraseId, const QString& behaviorOverride = {});
    Q_INVOKABLE void appendScreenPart(const QString& text, const QString& screenId, const QString& pageId, const QString& buttonId, bool spellingMode = false, const QString& languageTag = {}, bool mathMode = false);
    Q_INVOKABLE void removeLastPart(bool spellingMode = false);
    Q_INVOKABLE void clearMessage();
    Q_INVOKABLE void undoClearMessage();
    Q_INVOKABLE void holdOrSwapMessage();
    Q_INVOKABLE void holdExternalText(const QString& text);
    Q_INVOKABLE void showOnPartnerDisplay(const QString& text);
    Q_INVOKABLE void clearPartnerOverrideText();
    bool exportingAudio() const { return bool(m_exportCancelled); }
    Q_INVOKABLE void prepareAudioExport();
    Q_INVOKABLE void saveAudio(const QUrl& destination);
    Q_INVOKABLE void cancelAudioExport();
    Q_INVOKABLE void speakActiveMessage();
    Q_INVOKABLE void speakDirectText(const QString& text, bool recordHistory = false, const QString& recordingPath = {}, const QString& languageTag = {});
    Q_INVOKABLE void speakExternalText(const QString& text, const QString& recordingPath = {});
    Q_INVOKABLE void speakMessagePart(int index);
    Q_INVOKABLE void pauseSpeech();
    Q_INVOKABLE void resumeSpeech();
    Q_INVOKABLE void stopSpeech();
    Q_INVOKABLE void dismissNotice();
    Q_INVOKABLE void retryStorage();
    Q_INVOKABLE void playSelectionSound();

    // --- Typing Workspace & Typing Screen ---
    Q_INVOKABLE QObject* createRecorder(QObject* editor);
    Q_INVOKABLE void saveButtonRecording(const QString& boardId, const QString& buttonId, const QString& recording);
    Q_INVOKABLE void addPhrase(const QString& text, const QString& vocalization, const QString& categoryId, const QString& backgroundColor, const QString& imageUrl, bool isHidden = false, const QVariant& recording = {});
    Q_INVOKABLE void updatePhrase(const QString& id, const QString& text, const QString& vocalization, const QString& categoryId, const QString& backgroundColor, const QString& imageUrl, bool isHidden = false, const QVariant& recording = {});
    Q_INVOKABLE void deletePhrase(const QString& id);
    // Restores the latest deleted Phrase. A failed restore stays offered so it can be retried.
    Q_INVOKABLE void undoDeletePhrase();
    Q_INVOKABLE void dismissPhraseUndo();
    Q_INVOKABLE void movePhraseById(const QString& id, const QString& targetId);
    Q_INVOKABLE void addCategory(const QString& name);
    Q_INVOKABLE void renameCategory(const QString& id, const QString& name);
    Q_INVOKABLE void deleteCategory(const QString& id);
    Q_INVOKABLE void clearHistory();
    Q_INVOKABLE void refreshUsageLog();
    Q_INVOKABLE void setUsageLoggingEnabled(bool enabled);
    Q_INVOKABLE void clearUsageLog();
    Q_INVOKABLE void openUsageLogFolder();
    Q_INVOKABLE void requestPredictions(const QString& context);
    Q_INVOKABLE void applyPrediction(const QString& word);

    // --- Screens Workspace & Editor ---
    Q_INVOKABLE void beginScreenEdit();
    Q_INVOKABLE void undoScreenEdit();
    Q_INVOKABLE void finishScreenEdit(const QString& decision);
    Q_INVOKABLE void openScreen(const QString& screenId, const QString& boardId = {});
    Q_INVOKABLE void closeActiveScreen(const QString& expectedScreenId = {});
    Q_INVOKABLE void navigateToBoard(const QString& boardId, bool pushToStack = true);
    Q_INVOKABLE void navigateBackBoard();
    Q_INVOKABLE void navigateHomeBoard();
    /** Toggle Stay Here: suppress automatic returns on the active Page until the Communicator leaves it. Never saved. */
    Q_INVOKABLE void toggleStayOnCurrentPage();
    Q_INVOKABLE void createScreen(const QString& name, int rows, int columns, const QString& rootBoardName);
    Q_INVOKABLE void createKeyboardScreen(const QString& name, const QString& preset);
    Q_INVOKABLE void createCalculatorScreen(const QString& name);
    Q_INVOKABLE void renameScreen(const QString& screenId, const QString& name);
    Q_INVOKABLE void deleteScreen(const QString& screenId);
    Q_INVOKABLE void duplicateScreen(const QString& screenId);
    Q_INVOKABLE void toggleScreenLock(const QString& screenId);
    Q_INVOKABLE void addPage(const QString& screenId, const QString& name, int rows, int columns);
    Q_INVOKABLE void renamePage(const QString& screenId, const QString& boardId, const QString& name);
    Q_INVOKABLE void resizePage(const QString& screenId, const QString& boardId, int rows, int columns);
    Q_INVOKABLE void setStartPage(const QString& screenId, const QString& boardId);
    // Screen or Page settings editor. Results arrive as boardSettingsLoaded/Saved/Failed.
    Q_INVOKABLE void loadBoardSettings(const QString& screenId, const QString& boardId, bool forPage);
    Q_INVOKABLE void saveBoardSettings(const QString& screenId, const QString& boardId, bool forPage, const QVariantMap& choices);
    Q_INVOKABLE void deletePage(const QString& screenId, const QString& boardId);
    // Message bar actions editor for one Screen. Results arrive as messageBarActionsLoaded/Saved/Failed.
    // `actions` is a list of MessageBarAction names (empty = no controls) or null to restore defaults.
    Q_INVOKABLE void loadMessageBarActions(const QString& screenId);
    Q_INVOKABLE void saveMessageBarActions(const QString& screenId, const QString& boardId, const QVariant& actions);
    Q_INVOKABLE void upsertButton(const QString& boardId, int row, int col, const QString& label, const QString& vocalization, const QString& backgroundColor, const QString& borderColor, const QString& linkedBoardId, const QString& imageUrl, bool clearImage, const QStringList& actions, const QString& wordType, bool hidden, const QString& shape);
    Q_INVOKABLE void setButtonProperty(const QString& boardId, const QString& buttonId, const QString& field, const QString& value);
    Q_INVOKABLE void upsertButtonMap(const QVariantMap& data);
    Q_INVOKABLE void clearButton(const QString& boardId, int row, int col);
    Q_INVOKABLE void moveCell(const QString& boardId, int fromRow, int fromCol, int toRow, int toCol);
    Q_INVOKABLE void resizeCell(const QString& boardId, int row, int col, int rowSpan, int columnSpan);
    Q_INVOKABLE bool canShrinkPageWithoutDataLoss(int newRows, int newCols) const;
    // Page grid geometry from the shared keyguard rules: outerMargin, columnGap, rowGap,
    // cellWidth and cellHeight in logical pixels. Null spacing uses the Qt defaults.
    Q_INVOKABLE QVariantMap screenGridLayout(double width, double height, int columns, int rows, const QVariant& cellGapDp, const QVariant& outerMarginDp) const;
    // Pure, synchronous drag-and-resize placement previews using the shared ObfGrid rules.
    Q_INVOKABLE QVariantMap previewButtonMove(int fromRow, int fromCol, int toRow, int toCol) const;
    Q_INVOKABLE QVariantMap previewButtonResize(int row, int col, int rowSpan, int columnSpan) const;
    Q_INVOKABLE void activateScreenButton(const QVariantMap& cell, int start = 0, int end = 0);
    Q_INVOKABLE void toggleButtonHidden(const QString& screenId, const QString& boardId, const QString& buttonId);
    // Bulk visibility for one Page or the whole Screen. Counts arrive as buttonVisibilityLoaded;
    // the change as buttonVisibilitySaved or buttonVisibilityFailed. scope is "page" or "screen".
    Q_INVOKABLE void loadButtonVisibility(const QString& screenId, const QString& boardId);
    Q_INVOKABLE void setButtonsHidden(const QString& screenId, const QString& boardId, const QString& scope, bool hidden);
    Q_INVOKABLE void runWordFinder(const QString& screenId, const QString& query, bool includeHidden = false);
    Q_INVOKABLE void importScreenFile(const QString& path);
    Q_INVOKABLE void exportScreenObz(const QString& screenId, const QString& path);
    Q_INVOKABLE void exportScreenGridset(const QString& screenId, const QString& path);
    Q_INVOKABLE void exportScreenPdf(const QString& screenId, const QString& screenName, const QString& path);
    Q_INVOKABLE void previewSpeechImport(const QString& name, const QString& text, int paragraphsPerPage);
    Q_INVOKABLE void commitSpeechImport(const QString& name, const QString& text, int paragraphsPerPage);
    /// Reads a speech Screen back as text; answers with speechSourceLoaded.
    Q_INVOKABLE void loadSpeechSource(const QString& screenId);
    /// Saves edited text into the same Screen; answers with speechUpdateFinished.
    Q_INVOKABLE void updateSpeech(const QString& screenId, const QString& name, const QString& text,
                                  int paragraphsPerPage, bool allowLostButtons);
    Q_INVOKABLE void loadStarterCatalog();
    Q_INVOKABLE void previewStarterScreen(int cells, const QString& languageCode);
    Q_INVOKABLE void installStarterScreen(int cells, const QString& languageCode);

    // --- Speech, Voices & Pronunciation ---
    Q_INVOKABLE void setTtsEngine(const QString& engine);
    Q_INVOKABLE void selectVoice(const QVariantMap& voiceMap);
    Q_INVOKABLE void refreshVoices();
    Q_INVOKABLE void testVoice(const QString& sampleText = {});
    Q_INVOKABLE void refreshBackupVoices();
    /** An empty name goes back to the system's default voice for the language. */
    Q_INVOKABLE void setBackupVoice(const QString& language, const QString& name);
    Q_INVOKABLE void testBackupVoice(const QString& language, const QString& sampleText);
    Q_INVOKABLE void saveAzureConfig(const QString& endpoint, const QString& key);
    Q_INVOKABLE void clearAzureConfig();
    Q_INVOKABLE void saveGoogleConfig(const QString& apiKey);
    Q_INVOKABLE void clearGoogleConfig();
    Q_INVOKABLE void saveElevenLabsConfig(const QString& apiKey);
    Q_INVOKABLE void clearElevenLabsConfig();
    Q_INVOKABLE void loadElevenLabsUsage();
    Q_INVOKABLE void designElevenLabsVoice(const QString& description);
    Q_INVOKABLE void saveDesignedElevenLabsVoice(const QString& name, const QString& description, const QString& previewId);
    Q_INVOKABLE void playLocalAudioFile(const QString& path);
    Q_INVOKABLE void addPronunciation(const QString& word, const QString& phoneme, const QString& alphabet = QStringLiteral("alias"));
    Q_INVOKABLE void deletePronunciation(const QString& word);
    Q_INVOKABLE void setCallAudioEnabled(bool enabled);
    Q_INVOKABLE void setCallMixRealMic(bool enabled);
    Q_INVOKABLE void setCallRealMicSource(const QString& sourceName);
    Q_INVOKABLE void refreshMicrophones();

    // --- Symbols ---
    Q_INVOKABLE void downloadPictograms(const QString& locale);
    Q_INVOKABLE void cancelPictograms();
    Q_INVOKABLE void searchSymbols(const QString& query, const QString& symbolPackage = QStringLiteral("all"));
    Q_INVOKABLE void clearSymbolResults();
    // Copies a local photo's pixels into a PNG data URL no larger than maxEdge on either side.
    Q_INVOKABLE quint64 preparePhoto(const QUrl& file, int maxEdge = 512);
    Q_INVOKABLE void cacheSymbolImage(const QString& url);

    // --- Settings, Editing Access, Backup & KDE Desktop Integration ---
    Q_INVOKABLE void updateSettings(const QVariantMap& patch);
    Q_INVOKABLE void setKRunnerIncludeHistory(bool enabled);
    Q_INVOKABLE void refreshSpeechCache();
    Q_INVOKABLE void setSpeechCacheLimit(const QString& limit);
    /** Deletes generated speech only and reports kept or failed files in the status banner. */
    Q_INVOKABLE void clearSpeechCache();
    Q_INVOKABLE void setHideToTrayOnClose(bool enabled);
    Q_INVOKABLE void setAuditoryScanningEnabled(bool enabled);
    Q_INVOKABLE void setDbusExternalControlEnabled(bool enabled);
    Q_INVOKABLE void refreshEditingAccess();
    Q_INVOKABLE void setEditingPin(const QString& code);
    Q_INVOKABLE void unlockEditing(const QString& code);
    Q_INVOKABLE void lockEditing();
    Q_INVOKABLE void clearEditingPin(const QString& code);
    Q_INVOKABLE void exportBackup(const QString& path);
    Q_INVOKABLE void connectFolder(const QUrl& folder);
    Q_INVOKABLE void disconnectFolder();
    Q_INVOKABLE void refreshFolder();
    Q_INVOKABLE void authorizeDrive(const QString& provider);
    Q_INVOKABLE void disconnectDrive(const QString& id);
    Q_INVOKABLE void cancelDriveSignIn();
    Q_INVOKABLE void resolveConflict(const QVariantMap& review, const QString& choice);
    Q_INVOKABLE void restoreBackup(const QString& path);
    Q_INVOKABLE void installDesktopIntegration();
    Q_INVOKABLE void uninstallDesktopIntegration();
    Q_INVOKABLE QString stripFileUrl(const QString& urlOrPath) const;
    Q_INVOKABLE QUrl defaultExportFileUrl(const QString& baseName, const QString& extension) const;
    Q_INVOKABLE QUrl defaultExportFolderUrl() const;

signals:
    void audioExportReady(const QString& provider);
    void exportingAudioChanged();
    void audioSaved(const QUrl& destination);
    void typingWorkspaceRequested();
    // Asks the composer to take focus; a cursor >= 0 also moves the caret there.
    void composerFocusRequested(int cursor);
    void buttonRecordingSaved(const QString& boardId, const QString& buttonId, bool success);
    void sessionChanged();
    void settingsChanged();
    void typingChanged();
    void screenEditChanged();
    void screenEditDecisionNeeded();
    void screenEditFinished(bool success);
    void quitRequested();
    void folderPausedChanged();
    void folderSyncChanged();
    void screenEdited();
    void screensChanged();
    void activeBoardChanged();
    void pageStayChanged();
    void voicesChanged();
    void backupVoicesChanged();
    void speechConfigsChanged();
    void speechCacheChanged();
    void elevenLabsUsageChanged();
    void elevenLabsPreviewsChanged();
    void pronunciationsChanged();
    void editingAccessChanged();
    void predictionsChanged();
    void pictogramDownloadChanged();
    void symbolResultsChanged();
    void wordFinderResultsChanged();
    void starterCatalogChanged();
    void starterPreviewChanged();
    void speechImportPreviewChanged();
    void speechSourceLoaded(const QString& screenId, const QString& name, const QString& text, int paragraphsPerPage);
    /// When not saved, lostButtons is how many customized Buttons need confirmation, or 0 after an error.
    void speechUpdateFinished(bool saved, int lostButtons);
    void callAudioChanged();
    void availableMicrophonesChanged();
    void desktopIntegrationChanged();
    void busyChanged();
    void preloadFailedChanged();
    void bootstrappedChanged();
    void symbolSearchBusyChanged();
    void statusBannerChanged();
    void messageCleared(const QString& previousText);
    void cloudConfigSaved(const QString& provider, bool ok, const QString& errorMessage);
    void starterInstallFinished(bool ok, const QString& errorMessage);
    void editingUnlockResult(bool ok, const QString& message);
    void messageBarActionsLoaded(const QVariantMap& editor);
    void messageBarActionsSaved(const QVariantMap& editor);
    void messageBarActionsFailed(const QString& message);
    void screenCreated(const QString& screenId, const QString& rootBoardId);
    void screenInvalidated();
    void boardSettingsLoaded(const QVariantMap& editor);
    void boardSettingsSaved(const QVariantMap& editor);
    void boardSettingsFailed(const QString& message);
    void buttonVisibilityLoaded(const QVariantMap& summary);
    void buttonVisibilitySaved();
    void buttonVisibilityFailed(const QString& message);
    void windowActivationRequested(const QString& activationToken = {});
    void windowHiddenToTray();
    void partnerDisplayRequested();
    void photoPrepared(quint64 requestId, const QString& dataUrl);
    void symbolImageCached(const QString& originalUrl, const QString& localUrl);
    void backupExportFinished(bool ok, const QString& path);
    void availableScreensChanged();
    void krunnerIncludeHistoryChanged();
    void usageLogChanged();
    void hideToTrayOnCloseChanged();
    void auditoryScanningEnabledChanged();
    void dbusExternalControlEnabledChanged();
    void quittingChanged();
    void partnerOverrideTextChanged();
    void canUndoClearChanged();
    void phraseUndoChanged();
    void corruptStoragePathChanged();
    void accessPausedChanged();
    void accessResumeHoldActiveChanged();
    void accessActivated(const QString& targetId);
    void accessInputReset();

private:
    enum class EditState { Idle, Editing, Transition };
    EditState m_editState = EditState::Idle;
    bool m_canUndoScreenEdit = false;
    void changeScreenEdit(const QString& method, const QString& decision = {});
    void reconcileActiveScreen();
    void speakWithOptions(const QString& text, bool recordHistory, const QString& recordingPath, const QJsonObject& button);
    void requestDirectSpeech(const QString& text, bool recordHistory, const QString& recordingPath, bool visibleInHistory, const QJsonObject& button);
    enum class Pool { Core, Speech, Network };
    void runAsync(const QString& method, const QJsonObject& params, std::function<void(const CoreReply&)> onDone, bool showBusy = false, Pool pool = Pool::Core, quint64 speechReqId = 0);
    void syncFolder(const QString& method, QJsonObject params = {});
    void applyBootstrap(const QJsonObject& obj);
    struct MessageSpeech {
        quint64 generation;
        quint64 requestId;
        QList<QJsonObject> pending;
    };
    void queueMessageSpeech(std::shared_ptr<MessageSpeech>& speech);
    void speakNextPrepared(const std::shared_ptr<MessageSpeech>& speech);
    void applyButtonEdit(const QJsonObject& edit);
    void invalidatePredictions();
    void applySession(const QJsonValue& val);
    void mergePlaybackAndNotice(const QJsonValue& val);
    void applyTyping(const QJsonValue& val);
    void noteUsageLogWrite(const QJsonValue& result);
    void applyScreens(const QJsonValue& val);
    void applyBoardSnapshotIfCurrent(const QJsonObject& snapObj, const QString& expectedBoardId);
    /** After a vocabulary Button selection, move to the Page the shared return rule picks (Stay, Previous or Start Page). */
    void returnAfterSelection();
    /** On every Page change: drop Stay Here once the Communicator left its Page, then re-ask the core whether to offer it. */
    void refreshPageStay();
    void applyEditingAccess(const QJsonObject& obj);
    bool typingActionEnabled(const QVariantMap& action) const;
    void runTypingEffects(const QVariantList& effects, int index, int start, int end, std::shared_ptr<MessageSpeech> speech);
    QVariantList buildMessageBarScanItems(const QStringList& actions) const;
    void recordButtonUsage(const QVariantMap& cell, const QString& word);
    /** Reports a clear, including files kept or left behind. `result` is the core's speech cache outcome. */
    void showSpeechCleared(const QString& message, const QJsonObject& result);
    QString localizeCoreError(const QString& kind, const QString& rawMessage) const;
    void showBanner(const QString& msg, bool isError = false);
    void applySpeechCache(const QJsonObject& usage);
    void applyBackupVoices(const CoreReply& reply);
    void setBusy(bool b);
    QString callAccess(const QString& method, QJsonObject params = {});
    bool handleAccessKey(const QKeyEvent* event);
    void setAccessResumeHoldActive(bool active);

    QString m_dataDir;
    QJsonArray m_exportParts;
    std::shared_ptr<std::atomic_bool> m_exportCancelled;
    AudioSpeechEngine m_audio;
    ButtonPreviews m_previews;
    CoreBridge m_core;
    QThreadPool m_corePool;
    QThreadPool m_speechPool;
    QThreadPool m_networkPool;
    QThreadPool m_callAudioPool;
    QTimer m_predictionTimer;
    QTimer m_editingExpiryTimer;
    QTimer m_undoClearTimer;
    quint64 m_predictionRev = 0;
    QString m_pendingPredictionContext;

    QVariantMap m_session;
    QVariantMap m_settings;
    QVariantMap m_typing;
    QVariantList m_cloudDrives;
    bool m_authorizingDrive = false;
    QVariantList m_syncConflicts;
    QString m_folderStatus = QStringLiteral("Disconnected");
    bool m_folderPaused = false;
    bool m_folderConnected = false;
    bool m_folderSyncing = false;
    QVariantList m_screens;
    QVariantMap m_activeBoardSnapshot;
    QString m_activeScreenId;
    QString m_activeBoardId;
    QStringList m_boardStack;
    QVariantList m_voices;
    QVariantList m_backupVoices;
    QVariantMap m_selectedVoice;
    QVariantMap m_speechConfigs;
    QVariantMap m_speechCache;
    QVariantMap m_elevenLabsUsage;
    QVariantList m_elevenLabsPreviews;
    QVariantList m_pronunciations;
    QVariantMap m_editingAccess;
    QVariantMap m_predictions;
    void updatePictograms(const QString& method, const QJsonObject& params = {});
    QVariantMap m_pictogramDownload;
    QTimer m_pictogramTimer;
    QVariantList m_symbolResults;
    QString m_symbolSearchStatus;
    QVariantList m_wordFinderResults;
    QVariantList m_starterCatalog;
    QVariantMap m_starterPreview;
    QVariantList m_speechImportPreview;
    QStringList m_recentFiles;
    const bool m_speechAvailable = m_audio.playbackAvailable();
    const bool m_callAudioAvailable = m_audio.callRoutingAvailable();
    bool m_krunnerInstalled = false;
    bool m_krunnerIncludeHistory = false;
    QVariantMap m_usageLog;
    bool m_hideToTrayOnClose = false;
    bool m_auditoryScanningEnabled = false;
    bool m_dbusExternalControlEnabled = true;
    bool m_quitting = false;
    bool m_callAudioBusy = false;
    QVariantList m_availableMicrophones;
    QString m_partnerOverrideText;
    int m_busyCount = 0;
    bool m_busy = false;
    bool m_preloadFailed = false;
    bool m_bootstrapped = false;
    bool m_symbolSearchBusy = false;
    quint64 m_navGen = 0;
    quint64 m_pageStayGen = 0;
    bool m_canStayOnCurrentPage = false;
    QString m_canStayPageId;  // Page the availability was last answered for
    QString m_stayPageId;     // Page pinned by Stay Here; empty when off
    quint64 m_speakGen = 0;
    quint64 m_lastSpeechRequestId = 0;
    quint64 m_sessionRev = 0;
    quint64 m_photoRequestId = 0;
    quint64 m_symbolSearchGen = 0;
    quint64 m_messageBarActionsGen = 0;
    quint64 m_starterPreviewGen = 0;
    quint64 m_boardSettingsGen = 0;
    quint64 m_buttonVisibilityGen = 0;
    bool m_dwellLatched = false;
    double m_dwellLatchX = -1.0;
    double m_dwellLatchY = -1.0;
    QString m_dwellLatchTargetId;
    QElapsedTimer m_selectionClock;
    QElapsedTimer m_accessClock;
    QSet<QString> m_consumedAccessKeys;
    bool m_accessPaused = false;
    bool m_accessResumeHoldActive = false;
    QString m_lastClearedText;
    enum class PhraseUndoState { None, Ready, Restoring, Failed };
    struct PhraseUndo {
        qint64 deletionId = 0;
        QString text;
        PhraseUndoState state = PhraseUndoState::None;
    };
    PhraseUndo m_phraseUndo;
    void setPhraseUndo(PhraseUndo undo);
    QString m_corruptStoragePath;
    QString m_statusBanner;
    bool m_statusIsError = false;
};
