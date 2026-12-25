package io.github.jdreioe.wingmate.ui

import android.content.res.Resources
import com.hojmoseit.wingmate.R
import io.github.jdreioe.wingmate.application.BoardSetUseCase
import io.github.jdreioe.wingmate.application.GridsetExportResult
import io.github.jdreioe.wingmate.application.GridsetExporter
import io.github.jdreioe.wingmate.application.ObzExportResult
import io.github.jdreioe.wingmate.domain.CommunicationAction
import io.github.jdreioe.wingmate.domain.CommunicationSession
import io.github.jdreioe.wingmate.domain.FileStorage
import io.github.jdreioe.wingmate.domain.MessagePart
import io.github.jdreioe.wingmate.domain.Settings
import io.github.jdreioe.wingmate.domain.SoundPlayer
import io.github.jdreioe.wingmate.domain.Voice
import io.github.jdreioe.wingmate.domain.fromScreenButton
import io.github.jdreioe.wingmate.domain.withSmartGrammar
import io.github.jdreioe.wingmate.domain.obf.BoardSetGraph
import io.github.jdreioe.wingmate.domain.obf.ButtonActionSlot
import io.github.jdreioe.wingmate.domain.obf.ObfBoard
import io.github.jdreioe.wingmate.domain.obf.ObfButton
import io.github.jdreioe.wingmate.domain.obf.ObfButtonActionEffect
import io.github.jdreioe.wingmate.domain.obf.ObfMediaUrlLoader
import io.github.jdreioe.wingmate.domain.obf.ResolvedBoardSettings
import io.github.jdreioe.wingmate.domain.obf.alternateAction
import io.github.jdreioe.wingmate.domain.obf.applyBoardReturnBehavior
import io.github.jdreioe.wingmate.domain.obf.nGramPredictionInsertion
import io.github.jdreioe.wingmate.domain.obf.parseObfButtonActions
import io.github.jdreioe.wingmate.domain.obf.printableScreen
import io.github.jdreioe.wingmate.domain.obf.resolveObfLocalizedString
import io.github.jdreioe.wingmate.domain.obf.shouldAddBoardSelection
import io.github.jdreioe.wingmate.domain.obf.shouldSpeakSelectionImmediately
import io.github.jdreioe.wingmate.platform.ShareService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

internal suspend fun exportBoardSetAsObz(
    graph: BoardSetGraph?,
    useCase: BoardSetUseCase,
    shareService: ShareService?,
    exportedTemplate: String,
    exportCancelledMessage: String,
    exportErrorMessage: String,
): String {
    if (graph == null) return exportErrorMessage
    return try {
        when (val export = useCase.exportBoardSetAsObzResult(graph.boardSet.id)) {
            is ObzExportResult.Success -> {
                val fileName = "${graph.boardSet.name}.obz"
                if (shareService != null) {
                    if (shareService.shareFile(fileName, export.bytes)) {
                        exportedTemplate.replace("%NAME%", fileName)
                    } else {
                        exportCancelledMessage
                    }
                } else {
                    // Without a share sheet there is nowhere to deliver the file.
                    exportErrorMessage
                }
            }
            is ObzExportResult.Failure -> exportErrorMessage
        }
    } catch (failure: CancellationException) {
        throw failure
    } catch (_: Exception) {
        exportErrorMessage
    }
}

internal suspend fun exportBoardSetAsGridset(
    graph: BoardSetGraph?,
    useCase: BoardSetUseCase,
    settings: Settings,
    mediaUrlLoader: ObfMediaUrlLoader?,
    shareService: ShareService?,
    exportedTemplate: String,
    exportCancelledMessage: String,
    exportErrorMessage: String,
): String {
    if (graph == null) return exportErrorMessage
    return try {
        when (
            val export = useCase.exportBoardSetAsGridsetResult(
                boardSetId = graph.boardSet.id,
                appSettings = settings,
                loadUrl = mediaUrlLoader?.let { loader -> { url -> loader.load(url) } },
            )
        ) {
            is GridsetExportResult.Success -> {
                val fileName = GridsetExporter.sanitizeExportFileName(graph.boardSet.name, "gridset")
                if (shareService != null) {
                    if (shareService.shareFile(fileName, export.bytes)) {
                        exportedTemplate.replace("%NAME%", fileName)
                    } else {
                        exportCancelledMessage
                    }
                } else {
                    exportErrorMessage
                }
            }
            is GridsetExportResult.Failure -> exportErrorMessage
        }
    } catch (failure: CancellationException) {
        throw failure
    } catch (_: Exception) {
        exportErrorMessage
    }
}

/** Shares the whole Screen as a printable PDF, the fallback for when no device works (#227). */
internal suspend fun printBoardSetAsPdf(
    graph: BoardSetGraph?,
    settings: Settings,
    fileStorage: FileStorage,
    mediaUrlLoader: ObfMediaUrlLoader?,
    shareService: ShareService?,
    resources: Resources,
    exportedTemplate: String,
    exportCancelledMessage: String,
    exportErrorMessage: String,
): String {
    if (graph == null || shareService == null) return exportErrorMessage
    return try {
        val pdf = renderBoardPdf(
            pages = printableScreen(graph, settings.primaryLanguage),
            loadImage = { image -> loadObfImageBytes(image, fileStorage, mediaUrlLoader) },
            opensLabel = { link -> resources.getString(R.string.board_workspace_print_opens, link.title, link.pageNumber) },
        )
        val fileName = "${graph.boardSet.name}.pdf"
        if (shareService.shareFile(fileName, pdf)) {
            exportedTemplate.replace("%NAME%", fileName)
        } else {
            exportCancelledMessage
        }
    } catch (failure: CancellationException) {
        throw failure
    } catch (_: Exception) {
        exportErrorMessage
    }
}

internal fun handleWorkspaceButtonClick(
    button: ObfButton,
    activeGraph: BoardSetGraph,
    activeBoard: ObfBoard,
    workspace: BoardWorkspaceState,
    settings: Settings,
    resolvedBoardSettings: ResolvedBoardSettings,
    selectedVoice: Voice?,
    predictionButtonIds: List<String>,
    predictionsById: Map<String, String>,
    communicationSession: CommunicationSession,
    workspaceViewModel: BoardWorkspaceViewModel,
    fileStorage: FileStorage,
    soundPlayer: SoundPlayer,
    mediaUrlLoader: ObfMediaUrlLoader?,
    scope: CoroutineScope,
    unsupportedActionTemplate: String,
    onMarkButtonSelected: (String) -> Unit,
    onOpenNativeKeyboardDraft: (String) -> Unit,
) {
    handleWorkspaceButtonAction(
        button = button,
        slot = ButtonActionSlot.Primary,
        activeGraph = activeGraph,
        activeBoard = activeBoard,
        workspace = workspace,
        settings = settings,
        resolvedBoardSettings = resolvedBoardSettings,
        selectedVoice = selectedVoice,
        predictionButtonIds = predictionButtonIds,
        predictionsById = predictionsById,
        communicationSession = communicationSession,
        workspaceViewModel = workspaceViewModel,
        fileStorage = fileStorage,
        soundPlayer = soundPlayer,
        mediaUrlLoader = mediaUrlLoader,
        scope = scope,
        unsupportedActionTemplate = unsupportedActionTemplate,
        onMarkButtonSelected = onMarkButtonSelected,
        onOpenNativeKeyboardDraft = onOpenNativeKeyboardDraft,
    )
}

internal fun handleWorkspaceButtonAction(
    button: ObfButton,
    slot: ButtonActionSlot,
    activeGraph: BoardSetGraph,
    activeBoard: ObfBoard,
    workspace: BoardWorkspaceState,
    settings: Settings,
    resolvedBoardSettings: ResolvedBoardSettings,
    selectedVoice: Voice?,
    predictionButtonIds: List<String>,
    predictionsById: Map<String, String>,
    communicationSession: CommunicationSession,
    workspaceViewModel: BoardWorkspaceViewModel,
    fileStorage: FileStorage,
    soundPlayer: SoundPlayer,
    mediaUrlLoader: ObfMediaUrlLoader?,
    scope: CoroutineScope,
    unsupportedActionTemplate: String,
    onMarkButtonSelected: (String) -> Unit,
    onOpenNativeKeyboardDraft: (String) -> Unit,
) {
    val alternate = (slot as? ButtonActionSlot.Alternate)?.let { button.alternateAction(it.trigger) }
    if (slot is ButtonActionSlot.Alternate && alternate == null) return

    // #118: debounce gating lives in ObfButtonContent, which only dispatches accepted activations.
    onMarkButtonSelected(button.id)
    if (slot is ButtonActionSlot.Primary) {
        workspaceViewModel.onAction(BoardWorkspaceAction.WordFinderButtonActivated(activeBoard.id, button.id))
    }
    val rawActions = alternate?.resolvedActions() ?: button.resolvedActions()
    val actions = parseObfButtonActions(rawActions)
    if (actions.isNotEmpty()) {
        var navigateHome = false
        for (effect in actions) {
            when (effect) {
                is ObfButtonActionEffect.AppendText -> {
                    if (effect.text.isNotEmpty()) {
                        communicationSession.accept(
                            CommunicationAction.AppendPart(
                                part = MessagePart(
                                    displayText = effect.text,
                                    languageTag = button.locale,
                                    mathMode = button.mathMode,
                                ),
                                spellingMode = activeBoard.spellingMode,
                            )
                        )
                    }
                }
                is ObfButtonActionEffect.WrapSelection -> {
                    // Token sentences hold no selection, so wrap falls back
                    // to inserting prefix + fallback + suffix as one token.
                    val wrapped = effect.prefix + effect.fallback + effect.suffix
                    communicationSession.accept(
                        CommunicationAction.AppendPart(
                            part = MessagePart(
                                displayText = wrapped,
                                languageTag = button.locale,
                                mathMode = button.mathMode,
                            ),
                            spellingMode = activeBoard.spellingMode,
                        )
                    )
                }
                ObfButtonActionEffect.Backspace -> {
                    communicationSession.accept(
                        CommunicationAction.RemoveLastPart(activeBoard.spellingMode)
                    )
                }
                ObfButtonActionEffect.Clear -> {
                    communicationSession.accept(CommunicationAction.Clear)
                }
                ObfButtonActionEffect.Speak -> {
                    communicationSession.accept(
                        CommunicationAction.SpeakActive(
                            voice = selectedVoice,
                            cacheAudio = activeGraph.boardSet.cacheWholeSentences,
                        )
                    )
                }
                ObfButtonActionEffect.Home -> {
                    navigateHome = true
                }
                ObfButtonActionEffect.NativeKeyboard -> {
                    onOpenNativeKeyboardDraft(communicationSession.state.value.activeMessage.displayText)
                }
                ObfButtonActionEffect.Predictions -> {
                    val currentText = communicationSession.state.value.activeMessage.displayText
                    val insertion = predictionButtonIds
                        .indexOf(button.id)
                        .takeIf { it != -1 }
                        ?.let { predictionsById[button.id] }
                        ?.let { nGramPredictionInsertion(currentText, it) }
                    if (!insertion.isNullOrEmpty()) {
                        communicationSession.accept(
                            CommunicationAction.AppendPart(
                                part = MessagePart(
                                    displayText = insertion,
                                    languageTag = button.locale,
                                ),
                                spellingMode = activeBoard.spellingMode,
                                isPrediction = true,
                            )
                        )
                    }
                }
                ObfButtonActionEffect.Pause -> communicationSession.accept(CommunicationAction.Pause)
                ObfButtonActionEffect.Resume -> communicationSession.accept(CommunicationAction.Resume)
                ObfButtonActionEffect.Stop -> communicationSession.accept(CommunicationAction.Stop)
                ObfButtonActionEffect.SwapHeldMessage -> communicationSession.accept(CommunicationAction.SwapHeldMessage)
                ObfButtonActionEffect.ToggleSecondaryLanguage -> {
                    workspaceViewModel.onAction(
                        BoardWorkspaceAction.StatusChanged(
                            unsupportedActionTemplate.replace("%ACTION%", rawActions.firstOrNull().orEmpty())
                        )
                    )
                }
                is ObfButtonActionEffect.Unsupported -> {
                    workspaceViewModel.onAction(
                        BoardWorkspaceAction.StatusChanged(
                            unsupportedActionTemplate.replace("%ACTION%", effect.action)
                        )
                    )
                }
            }
        }
        if (navigateHome) {
            workspaceViewModel.onAction(
                BoardWorkspaceAction.GoHome(activeGraph.boardSet.rootBoardId)
            )
        }
        return
    }

    val linkTarget = if (alternate != null) alternate.loadBoard else button.loadBoard
    val linkedBoard = activeGraph.resolveLinkedBoard(linkTarget)
    if (linkedBoard != null) {
        workspaceViewModel.onAction(BoardWorkspaceAction.OpenBoard(linkedBoard.id))
        return
    }

    val shouldAdd = shouldAddBoardSelection(resolvedBoardSettings.activationBehavior)
    val part = if (alternate != null) {
        val spoken = resolveObfLocalizedString(
            strings = activeBoard.strings,
            locale = settings.primaryLanguage,
            rawValue = alternate.vocalization ?: alternate.label,
        )?.trim()?.takeIf(String::isNotEmpty)
        val display = resolveObfLocalizedString(
            strings = activeBoard.strings,
            locale = settings.primaryLanguage,
            rawValue = alternate.label ?: alternate.vocalization,
        )?.trim()?.takeIf(String::isNotEmpty) ?: spoken
        if (spoken != null && display != null) {
            // Alternate text keeps its own display/spoken text instead of inheriting the primary Button's label.
            MessagePart(
                displayText = display,
                spokenText = spoken,
                languageTag = button.locale,
                mathMode = button.mathMode,
            )
        } else null
    } else {
        val literal = MessagePart.fromScreenButton(
            screenId = activeGraph.boardSet.id,
            board = activeBoard,
            button = button,
            primaryLanguage = settings.primaryLanguage,
        )
        if (shouldAdd && resolvedBoardSettings.showMessageBar) {
            literal?.withSmartGrammar(communicationSession.state.value.activeMessage, activeBoard, button, settings)
        } else literal
    }
    if (part != null && shouldAdd) {
        communicationSession.accept(
            CommunicationAction.AppendPart(
                part = part,
                spellingMode = activeBoard.spellingMode,
            )
        )
    }
    val sound = if (alternate == null) {
        button.soundId?.let { id -> activeBoard.sounds.firstOrNull { it.id == id } }
    } else null
    if (shouldSpeakSelectionImmediately(
            resolvedBoardSettings.speechPolicy ?: settings.speechPolicy,
            resolvedBoardSettings.activationBehavior
        )
    ) {
        if (part != null) {
            communicationSession.accept(
                CommunicationAction.SpeakPart(
                    part = part,
                    voice = selectedVoice,
                )
            )
        } else if (sound != null) {
            scope.launch(Dispatchers.IO) {
                playButtonSound(
                    sound = sound,
                    fileStorage = fileStorage,
                    soundPlayer = soundPlayer,
                    urlLoader = mediaUrlLoader
                )
            }
        }
    }
    if (part != null || sound != null) {
        val returned = applyBoardReturnBehavior(
            behavior = resolvedBoardSettings.returnBehavior,
            currentBoardId = workspace.selectedBoardId,
            boardStack = workspace.boardStack,
            rootBoardId = activeGraph.boardSet.rootBoardId,
            stayOnCurrentPage = workspace.stayOnCurrentPage,
        )
        workspaceViewModel.onAction(
            BoardWorkspaceAction.RestorePosition(
                selectedBoardId = returned.first,
                boardStack = returned.second,
            )
        )
    }
}
