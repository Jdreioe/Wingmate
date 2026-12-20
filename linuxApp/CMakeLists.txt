cmake_minimum_required(VERSION 3.22)
project(wingmate-kde VERSION 1.12.0 LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_AUTOMOC ON)
set(CMAKE_AUTORCC ON)

include(CTest)
if(CMAKE_SYSTEM_NAME STREQUAL "Linux")
    option(WINGMATE_LINUX_INTEGRATIONS "Enable Plasma services and Linux audio" ON)
elseif(WIN32)
    set(WINGMATE_LINUX_INTEGRATIONS OFF)
    find_package(Qt6 REQUIRED COMPONENTS Multimedia)
    add_library(wingmate_windows_audio STATIC src/WindowsAudio.cpp src/WindowsVoices.cpp)
    target_compile_definitions(wingmate_windows_audio PUBLIC WINGMATE_WINDOWS_AUDIO)
    target_compile_options(wingmate_windows_audio PRIVATE "$<$<CXX_COMPILER_ID:MSVC>:/utf-8>")
    target_link_libraries(wingmate_windows_audio PUBLIC Qt6::Multimedia PRIVATE windowsapp)
else()
    message(FATAL_ERROR "Wingmate desktop supports Linux and Windows")
endif()

option(WINGMATE_CORE_ONLY "Build the JVM bridge and its Qt test without the desktop UI" OFF)
if(WIN32 OR WINGMATE_CORE_ONLY)
    find_package(Qt6 REQUIRED COMPONENTS Core)
    find_package(JNI REQUIRED COMPONENTS JVM)
    add_library(wingmate_jvm STATIC src/JvmCore.cpp)
    target_link_libraries(wingmate_jvm PRIVATE Qt6::Core JNI::JVM)
    target_compile_definitions(wingmate_jvm PRIVATE
        WINGMATE_CLASSPATH_FILE="${CMAKE_CURRENT_SOURCE_DIR}/bindings/build/desktop/classpath.txt")
    set(WINGMATE_CORE_LIB wingmate_jvm)
    if(BUILD_TESTING)
        find_package(Qt6 REQUIRED COMPONENTS Gui Test)
        add_executable(wingmate-core-tests tests/CoreBridgeTest.cpp src/CoreBridge.cpp
            src/AudioSpeechEngine.h)
        if(WIN32)
            target_link_libraries(wingmate-core-tests PRIVATE wingmate_windows_audio)
        else()
            target_sources(wingmate-core-tests PRIVATE src/UnavailableAudio.cpp)
        endif()
        target_include_directories(wingmate-core-tests PRIVATE src)
        target_link_libraries(wingmate-core-tests PRIVATE Qt6::Gui Qt6::Test wingmate_jvm)
        if(MSVC)
            target_compile_options(wingmate-core-tests PRIVATE /utf-8)
        endif()
        add_test(NAME wingmate-core-tests COMMAND wingmate-core-tests)
    endif()
    if(WINGMATE_CORE_ONLY)
        return()
    endif()
else()
    if(CMAKE_BUILD_TYPE STREQUAL "Release" OR CMAKE_BUILD_TYPE STREQUAL "RelWithDebInfo")
        set(_default_core_variant "releaseStatic")
    else()
        set(_default_core_variant "debugStatic")
    endif()
    set(WINGMATE_CORE_VARIANT "${_default_core_variant}" CACHE STRING "Kotlin/Native staticLib variant (debugStatic or releaseStatic)")
    find_package(CURL REQUIRED)
    find_package(ZLIB REQUIRED)
    find_package(Threads REQUIRED)
    set(_core_path "${CMAKE_CURRENT_SOURCE_DIR}/bindings/build/bin/linuxX64/${WINGMATE_CORE_VARIANT}/libwingmate_core.a")
    set(WINGMATE_CORE_LIB "" CACHE FILEPATH "Override the Kotlin/Native archive or import library")
    if(NOT WINGMATE_CORE_LIB)
        set(WINGMATE_CORE_LIB "${_core_path}")
    endif()
    if(NOT EXISTS "${WINGMATE_CORE_LIB}")
        message(STATUS "Before linking, provide ${WINGMATE_CORE_LIB} or set WINGMATE_CORE_LIB")
    endif()

endif()

find_package(Qt6 REQUIRED COMPONENTS
    Core
    Network
    Gui
    Qml
    Quick
    QuickControls2
    Widgets
    Svg
    PrintSupport
)
find_package(KF6I18n REQUIRED)
if(WINGMATE_LINUX_INTEGRATIONS)
    find_package(Qt6 REQUIRED COMPONENTS DBus)
    find_package(ECM 6.0.0 REQUIRED NO_MODULE)
    list(APPEND CMAKE_MODULE_PATH ${ECM_MODULE_PATH})
    include(KDEInstallDirs)
    include(ECMFindQmlModule)
    ecm_find_qmlmodule(org.kde.kirigami REQUIRED)
    ecm_find_qmlmodule(org.kde.kirigamiaddons.formcard REQUIRED)
    ecm_find_qmlmodule(org.kde.kirigamiaddons.settings REQUIRED)
    ecm_find_qmlmodule(org.kde.kirigamiaddons.components REQUIRED)
    ecm_find_qmlmodule(org.kde.kirigamiaddons.delegates REQUIRED)
endif()

add_library(wingmate_kde_lib STATIC
    src/AudioExport.cpp
    src/AudioExport.h
    src/PersonalRecorder.cpp
    src/PersonalRecorder.h
    src/AudioSpeechEngine.h
    src/ButtonPreviews.cpp
    src/ButtonPreviews.h
    src/CoreBridge.cpp
    src/CoreBridge.h
    src/PdfExporter.cpp
    src/PdfExporter.h
    src/WingmateController.cpp
    src/WingmateController.h
    src/wingmate_core_capi.h
)

target_compile_definitions(wingmate_kde_lib PUBLIC WINGMATE_VERSION="${PROJECT_VERSION}")
target_include_directories(wingmate_kde_lib PUBLIC "${CMAKE_CURRENT_SOURCE_DIR}/src")
target_link_libraries(wingmate_kde_lib PUBLIC
    Qt6::Core
    Qt6::Network
    Qt6::Gui
    Qt6::Qml
    Qt6::Quick
    Qt6::QuickControls2
    Qt6::Widgets
    Qt6::Svg
    Qt6::PrintSupport
    KF6::I18n
    KF6::I18nQml
    "${WINGMATE_CORE_LIB}"
)
if(WIN32)
    target_compile_options(wingmate_kde_lib PUBLIC "$<$<CXX_COMPILER_ID:MSVC>:/utf-8>")
else()
    target_link_options(wingmate_kde_lib INTERFACE "-Wl,--gc-sections")
    target_link_libraries(wingmate_kde_lib PUBLIC CURL::libcurl ZLIB::ZLIB Threads::Threads resolv dl m)
endif()

if(WINGMATE_LINUX_INTEGRATIONS)
    target_compile_definitions(wingmate_kde_lib PUBLIC WINGMATE_LINUX_INTEGRATIONS)
    target_link_libraries(wingmate_kde_lib PUBLIC Qt6::DBus)
    target_sources(wingmate_kde_lib PRIVATE
        src/AudioSpeechEngine.cpp
        src/DesktopIntegration.cpp
        src/DesktopIntegration.h
        src/KRunnerAdaptor.cpp
        src/KRunnerAdaptor.h
        src/AppDBusAdaptor.cpp
        src/AppDBusAdaptor.h
        src/TrayManager.cpp
        src/TrayManager.h
    )
elseif(WIN32)
    target_link_libraries(wingmate_kde_lib PUBLIC wingmate_windows_audio)
else()
    target_sources(wingmate_kde_lib PRIVATE
        src/DesktopAppearance.cpp
        src/DesktopAppearance.h
        src/UnavailableAudio.cpp
    )
endif()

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
        qml/components/ScreenPointer.qml
        qml/components/DwellArea.qml
        qml/components/FittedMenu.qml
        qml/components/FormDialog.qml
        qml/components/RestAction.qml
        qml/components/MessageBar.qml
        qml/components/PhotoPicker.qml
        qml/components/TypingActionStrip.qml
        qml/components/PageBackgroundView.qml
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
        qml/dialogs/MessageBarActionsDialog.qml
        qml/dialogs/EditingAccessDialog.qml
        qml/dialogs/WelcomeDialog.qml
        qml/dialogs/BoardSettingsDialog.qml
        qml/dialogs/ButtonVisibilityDialog.qml
)

target_link_libraries(wingmate-kde PRIVATE wingmate_kde_lib)

if(WINGMATE_LINUX_INTEGRATIONS)
    target_sources(wingmate-kde PRIVATE src/PlasmaStartup.cpp desktop.qrc)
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
else()
    install(TARGETS wingmate-kde RUNTIME DESTINATION bin)
endif()

ki18n_install(po)

if(BUILD_TESTING)
    find_package(Qt6 REQUIRED COMPONENTS Test)
    add_executable(wingmate-desktop-tests tests/DesktopTest.cpp)
    target_link_libraries(wingmate-desktop-tests PRIVATE wingmate_kde_lib Qt6::Test)
    add_test(NAME wingmate-desktop-tests COMMAND wingmate-desktop-tests)

    if(WINGMATE_LINUX_INTEGRATIONS)
        add_executable(wingmate-kde-tests tests/WingmateKdeTest.cpp)
        target_link_libraries(wingmate-kde-tests PRIVATE wingmate_kde_lib Qt6::Test)
        add_test(NAME wingmate-kde-tests COMMAND wingmate-kde-tests)
    endif()
endif()
