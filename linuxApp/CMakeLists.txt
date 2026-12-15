cmake_minimum_required(VERSION 3.22)
project(wingmate-kde VERSION 1.12.0 LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_AUTOMOC ON)
set(CMAKE_AUTORCC ON)

find_package(ECM 6.0.0 REQUIRED NO_MODULE)
set(CMAKE_MODULE_PATH ${ECM_MODULE_PATH})
include(KDEInstallDirs)
include(ECMFindQmlModule)

find_package(Qt6 REQUIRED COMPONENTS
    Core
    Gui
    Qml
    Quick
    QuickControls2
    DBus
    Widgets
    Svg
    PrintSupport
    Test
)
find_package(KF6I18n REQUIRED)
find_package(CURL REQUIRED)
find_package(ZLIB REQUIRED)
find_package(Threads REQUIRED)

ecm_find_qmlmodule(org.kde.kirigami REQUIRED)
ecm_find_qmlmodule(org.kde.kirigamiaddons.formcard REQUIRED)
ecm_find_qmlmodule(org.kde.kirigamiaddons.settings REQUIRED)
ecm_find_qmlmodule(org.kde.kirigamiaddons.components REQUIRED)
ecm_find_qmlmodule(org.kde.kirigamiaddons.delegates REQUIRED)

if(CMAKE_BUILD_TYPE STREQUAL "Release" OR CMAKE_BUILD_TYPE STREQUAL "RelWithDebInfo")
    set(_default_core_variant "releaseStatic")
else()
    set(_default_core_variant "debugStatic")
endif()
set(WINGMATE_CORE_VARIANT "${_default_core_variant}" CACHE STRING "Kotlin/Native staticLib variant (debugStatic or releaseStatic)")
set(WINGMATE_CORE_LIB "${CMAKE_CURRENT_SOURCE_DIR}/bindings/build/bin/linuxX64/${WINGMATE_CORE_VARIANT}/libwingmate_core.a")

if(NOT EXISTS "${WINGMATE_CORE_LIB}")
    message(FATAL_ERROR "libwingmate_core.a not found at ${WINGMATE_CORE_LIB}. Build it first with: ./gradlew :linuxApp:bindings:linkDebugStaticLinuxX64")
endif()

add_library(wingmate_kde_lib STATIC
    src/AudioSpeechEngine.cpp
    src/PersonalRecorder.cpp
    src/PersonalRecorder.h
    src/AudioSpeechEngine.h
    src/CoreBridge.cpp
    src/CoreBridge.h
    src/DesktopIntegration.cpp
    src/DesktopIntegration.h
    src/KRunnerAdaptor.cpp
    src/KRunnerAdaptor.h
    src/AppDBusAdaptor.cpp
    src/AppDBusAdaptor.h
    src/PdfExporter.cpp
    src/PdfExporter.h
    src/TrayManager.cpp
    src/TrayManager.h
    src/WingmateController.cpp
    src/WingmateController.h
    src/wingmate_core_capi.h
)

target_compile_definitions(wingmate_kde_lib PUBLIC WINGMATE_VERSION="${PROJECT_VERSION}")
target_include_directories(wingmate_kde_lib PUBLIC "${CMAKE_CURRENT_SOURCE_DIR}/src")
target_link_options(wingmate_kde_lib INTERFACE "-Wl,--gc-sections")
target_link_libraries(wingmate_kde_lib PUBLIC
    Qt6::Core
    Qt6::Gui
    Qt6::Qml
    Qt6::Quick
    Qt6::QuickControls2
    Qt6::DBus
    Qt6::Widgets
    Qt6::Svg
    Qt6::PrintSupport
    KF6::I18n
    KF6::I18nQml
    "${WINGMATE_CORE_LIB}"
    CURL::libcurl
    ZLIB::ZLIB
    Threads::Threads
    resolv
    dl
    m
)

qt_add_executable(wingmate-kde
    src/main.cpp
    resources.qrc
)

qt_add_qml_module(wingmate-kde
    URI Wingmate
    VERSION 1.0
    RESOURCE_PREFIX /qt/qml
    NO_CACHEGEN
    QML_FILES
        qml/Main.qml
        qml/components/AacTileButton.qml
        qml/components/DwellArea.qml
        qml/components/MessageBar.qml
        qml/components/PhotoPicker.qml
        qml/components/RecordingEditor.qml
        qml/pages/TypingPage.qml
        qml/pages/ScreensLibraryPage.qml
        qml/pages/ActiveScreenPage.qml
        qml/pages/ScreenInspectorPanel.qml
        qml/pages/PartnerDisplayWindow.qml
        qml/pages/settings/SpeechSettingsTab.qml
        qml/pages/settings/DisplaySettingsTab.qml
        qml/pages/settings/AccessibilitySettingsTab.qml
        qml/pages/settings/SyncBackupSettingsTab.qml
        qml/pages/settings/PrivacySettingsTab.qml
        qml/pages/settings/GeneralKdeSettingsTab.qml
        qml/pages/settings/PronunciationSettingsTab.qml
        qml/dialogs/AddEditPhraseDialog.qml
        qml/dialogs/SymbolSearchDialog.qml
        qml/dialogs/WordFinderDialog.qml
        qml/dialogs/StarterScreensDialog.qml
        qml/dialogs/SpeechImportDialog.qml
        qml/dialogs/CloudTtsSetupDialog.qml
        qml/dialogs/EditingAccessDialog.qml
        qml/dialogs/WelcomeDialog.qml
)

target_link_libraries(wingmate-kde PRIVATE wingmate_kde_lib)

configure_file(
    ${CMAKE_CURRENT_SOURCE_DIR}/data/io.github.jdreioe.wingmate.service.in
    ${CMAKE_CURRENT_BINARY_DIR}/io.github.jdreioe.wingmate.service
    @ONLY
)

install(TARGETS wingmate-kde ${KDE_INSTALL_TARGETS_DEFAULT_ARGS})
install(FILES data/io.github.jdreioe.wingmate.desktop DESTINATION ${KDE_INSTALL_APPDIR})
install(FILES data/io.github.jdreioe.wingmate.metainfo.xml DESTINATION ${KDE_INSTALL_METAINFODIR})
install(FILES data/io.github.jdreioe.wingmate.svg DESTINATION ${KDE_INSTALL_ICONDIR}/hicolor/scalable/apps)
install(FILES data/wingmate-krunner.desktop DESTINATION ${KDE_INSTALL_DATADIR}/krunner/dbusplugins)
install(FILES ${CMAKE_CURRENT_BINARY_DIR}/io.github.jdreioe.wingmate.service DESTINATION ${KDE_INSTALL_DBUSSERVICEDIR})
ki18n_install(po)

enable_testing()
add_executable(wingmate-kde-tests tests/WingmateKdeTest.cpp)
target_link_libraries(wingmate-kde-tests PRIVATE wingmate_kde_lib Qt6::Test)
add_test(NAME wingmate-kde-tests COMMAND wingmate-kde-tests)
