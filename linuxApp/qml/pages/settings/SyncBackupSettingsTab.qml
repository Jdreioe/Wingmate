import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Dialogs
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.formcard as FormCard

import "../../components"
import "../../dialogs"

FormCard.FormCardPage {
    id: syncTab
    title: i18n("Sync, Backup & Restore")

    property string pendingRestoreFile: ""
    property bool resumeRestoreAfterExport: false

    EditingAccessDialog {
        id: localEditingDialog
        parent: syncTab.Controls.Overlay.overlay
    }

    function canModifyData(onUnlocked) {
        if (wingmate.editingAccess && wingmate.editingAccess.enabled && !wingmate.editingAccess.unlocked) {
            localEditingDialog.openWithCallback(onUnlocked || null)
            return false
        }
        if (onUnlocked) onUnlocked()
        return true
    }

    Connections {
        target: wingmate
        function onBackupExportFinished(ok, path) {
            if (!syncTab.resumeRestoreAfterExport) return
            syncTab.resumeRestoreAfterExport = false
            if (ok && syncTab.pendingRestoreFile.length > 0) {
                restoreConfirmDialog.open()
            }
        }
    }

    FolderDialog {
        id: syncFolder
        title: i18n("Choose a local or OS-synced folder")
        onAccepted: syncTab.canModifyData(function() { wingmate.connectFolder(syncFolder.selectedFolder) })
    }

    FileDialog {
        id: exportBackupDialog
        title: i18n("Save Complete Wingmate Backup")
        fileMode: FileDialog.SaveFile
        defaultSuffix: "wingmate-backup"
        nameFilters: [i18n("Wingmate Backup (*.wingmate-backup)"), i18n("All files (*)")]
        onAccepted: {
            wingmate.exportBackup(selectedFile.toString())
        }
        onRejected: {
            syncTab.resumeRestoreAfterExport = false
        }
    }

    FileDialog {
        id: restoreBackupDialog
        title: i18n("Select Wingmate Backup to Restore")
        fileMode: FileDialog.OpenFile
        nameFilters: [i18n("Wingmate Backup (*.wingmate-backup *.zip)"), i18n("All files (*)")]
        onAccepted: {
            syncTab.pendingRestoreFile = selectedFile.toString()
            restoreConfirmDialog.open()
        }
    }

    Kirigami.PromptDialog {
        id: restoreConfirmDialog
        parent: syncTab.Controls.Overlay.overlay
        title: i18n("Replace All Local Data?")
        subtitle: i18n("Restoring this backup replaces all phrases, Screens, spoken history, pronunciation rules, and settings on this computer.")
        standardButtons: Kirigami.Dialog.NoButton
        RowLayout {
            Layout.fillWidth: true
            spacing: Kirigami.Units.smallSpacing
            Controls.Button {
                id: restoreExportFirstBtn
                text: i18n("Export Current Backup First…")
                icon.name: "document-save-as-symbolic"
                onClicked: {
                    syncTab.resumeRestoreAfterExport = true
                    restoreConfirmDialog.close()
                    exportBackupDialog.currentFolder = wingmate.defaultExportFolderUrl()
                    exportBackupDialog.selectedFile = wingmate.defaultExportFileUrl("Wingmate-Backup", "wingmate-backup")
                    exportBackupDialog.open()
                }
                DwellArea { target: restoreExportFirstBtn }
            }
            Item { Layout.fillWidth: true }
            Controls.Button {
                id: restoreCancelBtn
                text: i18n("Cancel")
                icon.name: "dialog-cancel"
                onClicked: restoreConfirmDialog.close()
                DwellArea { target: restoreCancelBtn }
            }
            Controls.Button {
                id: restoreConfirmBtn
                text: i18n("Restore Backup")
                icon.name: "document-open-symbolic"
                highlighted: true
                onClicked: {
                    const target = syncTab.pendingRestoreFile
                    syncTab.pendingRestoreFile = ""
                    restoreConfirmDialog.close()
                    if (target.length > 0) wingmate.restoreBackup(target)
                }
                DwellArea { target: restoreConfirmBtn }
            }
        }
    }

    FormCard.FormHeader { title: i18n("Screen Sync") }
    FormCard.FormCard {
        FormCard.FormTextDelegate {
            text: {
                if (wingmate.folderSyncing) return i18n("Checking folder…")
                switch (wingmate.folderStatus) {
                case "Changed": return i18n("The Screen changed again. Review the latest copies before choosing.")
                case "Resolved": return i18n("Conflict resolved. Pending changes will sync on the next check.")
                case "Synced": return i18n("Screens synced")
                case "ReadOnly": return i18n("Read-only access. Some changes stay on this computer.")
                case "Conflict": return i18n("Conflicting edits. Both copies are kept. Sync has stopped for affected Screens.")
                case "Failed": return i18n("Sync failed. Check Editing and storage access, then try again. Local Screens are still available.")
                case "Deferred": return i18n("Close the open Screen to receive its update.")
                default: return i18n("Folder disconnected")
                }
            }
            description: i18n("Everyone with folder access can read your Screens. Wingmate exchanges all user Screens, including names, Pages, media and defaults, as OBZ files in the Wingmate subfolder. Messages, History, Backups and credentials stay private. Disconnecting keeps both local and shared files.")
        }
        FormCard.FormButtonDelegate {
            visible: !wingmate.folderConnected
            enabled: !wingmate.folderSyncing && !wingmate.folderPaused
            text: i18n("Connect Folder…")
            icon.name: "folder-open-symbolic"
            onClicked: syncTab.canModifyData(function() { syncFolder.open() })
        }
        FormCard.FormButtonDelegate {
            visible: wingmate.folderConnected || wingmate.syncConflicts.length > 0
            enabled: !wingmate.folderSyncing && !wingmate.folderPaused
            text: i18n("Sync Now")
            icon.name: "view-refresh-symbolic"
            onClicked: wingmate.refreshFolder()
        }
        FormCard.FormTextDelegate {
            visible: wingmate.folderPaused
            text: i18n("Finish editing to sync Screens.")
        }
        FormCard.FormButtonDelegate {
            visible: wingmate.folderConnected
            enabled: !wingmate.folderSyncing
            text: i18n("Disconnect Folder")
            icon.name: "network-disconnect-symbolic"
            onClicked: syncTab.canModifyData(function() { wingmate.disconnectFolder() })
        }
    }

    Repeater {
        model: wingmate.syncConflicts
        delegate: FormCard.FormCard {
            id: conflictCard
            required property var modelData
            FormCard.FormButtonDelegate {
                text: i18n("Resolve conflict for %1…", conflictCard.modelData.name)
                description: {
                    if (wingmate.activeScreenId === conflictCard.modelData.id)
                        return i18n("Close this Screen before resolving the conflict.")
                    if (!conflictCard.modelData.revision)
                        return i18n("The shared copy is unavailable. Use Sync Now to retry.")
                    return i18n("Both copies have edits. Sync is paused for this Screen.")
                }
                enabled: !wingmate.folderPaused && !wingmate.folderSyncing
                    && wingmate.activeScreenId !== conflictCard.modelData.id && !!conflictCard.modelData.revision
                onClicked: {
                    const review = Object.assign({}, conflictCard.modelData)
                    syncTab.canModifyData(function() {
                        resolution.review = review
                        resolution.open()
                    })
                }
            }
        }
    }

    Kirigami.PromptDialog {
        id: resolution
        parent: syncTab.Controls.Overlay.overlay
        property var review: ({})
        title: i18n("Resolve edits to %1", review.name || "")
        subtitle: i18n("Cancel keeps both copies unchanged and leaves sync paused for this Screen.")
        standardButtons: Kirigami.Dialog.Cancel
        function choose(choice) {
            wingmate.resolveConflict(review, choice)
            close()
        }
        ColumnLayout {
            enabled: !wingmate.folderSyncing && !wingmate.folderPaused && wingmate.activeScreenId !== resolution.review.id
            FormCard.FormButtonDelegate {
                Layout.fillWidth: true
                text: i18n("Save Shared Copy as Another Screen")
                description: i18n("Keep your edits here and save the shared version separately. The next sync can publish both Screens.")
                onClicked: resolution.choose("save_remote_as_copy")
            }
            FormCard.FormButtonDelegate {
                Layout.fillWidth: true
                text: i18n("Replace Local Screen")
                description: i18n("Discard your unsent edits and use the shared version. The local lock stays in place.")
                onClicked: resolution.choose("use_remote")
            }
            FormCard.FormButtonDelegate {
                Layout.fillWidth: true
                visible: !!resolution.review.writable
                text: i18n("Overwrite Shared Screen")
                description: i18n("Replace the shared edits with your local version for everyone.")
                onClicked: resolution.choose("keep_local")
            }
            Controls.Label {
                visible: !resolution.review.writable
                text: i18n("The shared copy is read-only.")
            }
        }
    }

    FormCard.FormHeader { title: i18n("Complete Local-First Backup") }
    FormCard.FormGridContainer {
        Layout.fillWidth: true

        FormCard.FormButtonDelegate {
            text: i18n("Export Backup…")
            description: i18n("Save a portable .wingmate-backup archive for Wingmate on Android, iOS, Linux, or Windows")
            icon.name: "document-save-as-symbolic"
            onClicked: {
                exportBackupDialog.currentFolder = wingmate.defaultExportFolderUrl()
                exportBackupDialog.selectedFile = wingmate.defaultExportFileUrl("Wingmate-Backup", "wingmate-backup")
                exportBackupDialog.open()
            }
        }

        FormCard.FormButtonDelegate {
            text: i18n("Restore Backup…")
            description: i18n("Restore phrases, Screens, history, and settings from a backup file")
            icon.name: "document-open-symbolic"
            onClicked: syncTab.canModifyData(function() { restoreBackupDialog.open() })
        }
    }

    FormCard.FormHeader { title: i18n("What Is Included") }
    FormCard.FormCard {
        FormCard.FormTextDelegate {
            text: i18n("Local backups")
            description: i18n("Complete backups include your messages, phrases, Screens, history, pronunciation dictionary, and settings — never your cloud API keys or editing PIN.")
        }
        FormCard.FormDelegateSeparator {}
        FormCard.FormTextDelegate {
            text: i18n("Vocabulary Packages (OBF / OBZ / Grid 3)")
            description: i18n("To share or import reusable Screens without personal history or settings, use the Import and Export menus in Screens.")
        }
    }

    Item { Layout.preferredHeight: Kirigami.Units.largeSpacing }
}
