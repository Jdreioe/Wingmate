#!/usr/bin/env python3
"""Build the KDE dependencies and stage the relocatable Windows app folder.

  package.py deps  --prefix DIR --work DIR [-- extra CMake arguments]
  package.py stage --app DIR --kde DIR --vcpkg DIR --jdk DIR --core DIR --out DIR

`deps` builds pinned KDE Frameworks from release tarballs into one prefix. It runs on Linux too,
which is how the pins and options are checked without a Windows machine. `stage` lays out the
folder the installer ships; see docs/WINDOWS_INSTALLER.md for the layout.
"""
import argparse
import filecmp
import hashlib
import os
import shutil
import subprocess
import sys
import tarfile
import urllib.request
from pathlib import Path

KF = "6.33.0"
KF_URL = f"https://download.kde.org/stable/frameworks/{KF[:4]}"

# Build order follows the dependency graph. Every package is pinned by SHA-256.
PACKAGES = [
    ("extra-cmake-modules", f"{KF_URL}/extra-cmake-modules-{KF}.tar.xz",
     "fac715dbed88a9faa8ca0c43d7c2fc83d748707a5038178c472ed469cef6fd12", []),
    ("ki18n", f"{KF_URL}/ki18n-{KF}.tar.xz",
     "fcf97b077d407a0bdc1158412f4a03f91fb4b823e3fe408f6d9814f5597e0fd3", []),
    ("kcoreaddons", f"{KF_URL}/kcoreaddons-{KF}.tar.xz",
     "911158054cc15842fdef00f6777c8de3365fd2e730b4c7470242032c5fa64e02", ["-DENABLE_INOTIFY=OFF"]),
    ("kconfig", f"{KF_URL}/kconfig-{KF}.tar.xz",
     "d99d1d45b9bf21c50196eee6a0d57c16019941055c74a511d6bf5b63b6512cf4", []),
    ("kguiaddons", f"{KF_URL}/kguiaddons-{KF}.tar.xz",
     "741ba03a63b8ae9f48aec5e32a1bd5cf4f7a29b040f75d7c863db1aca57124d9",
     ["-DWITH_WAYLAND=OFF", "-DWITH_X11=OFF", "-DBUILD_GEO_SCHEME_HANDLER=OFF"]),
    ("kwidgetsaddons", f"{KF_URL}/kwidgetsaddons-{KF}.tar.xz",
     "3d4dcdf574b6437683754e4b19ab82d40e73e0c910473a1822c592b16e1bab31", []),
    ("karchive", f"{KF_URL}/karchive-{KF}.tar.xz",
     "0d084f20f3977f3cb94aa2cceb49204178fe65bd273ac0339e784b66cec5ef59",
     ["-DWITH_BZIP2=OFF", "-DWITH_LIBLZMA=OFF", "-DWITH_OPENSSL=OFF", "-DWITH_LIBZSTD=OFF"]),
    ("kcolorscheme", f"{KF_URL}/kcolorscheme-{KF}.tar.xz",
     "211f14bba1a160ace047dbef59561fc230507b843daaa8403d2023c9e3c89f27", []),
    ("kcrash", f"{KF_URL}/kcrash-{KF}.tar.xz",
     "4ce5e146185f01044cc31b3b06ad7b1c3e089e06f06cdd2de2ee79264c769559", ["-DWITH_X11=OFF"]),
    ("breeze-icons", f"{KF_URL}/breeze-icons-{KF}.tar.xz",
     "e1e6d57c1d6c0552c6fff61caff02af857ea46d65c37e9c370b68e6c6dbe15e3",
     # The icons library target is what generates the recolored dark icons; it is not shipped.
     ["-DWITH_ICON_GENERATION=OFF"]),
    ("kiconthemes", f"{KF_URL}/kiconthemes-{KF}.tar.xz",
     "02a08e602b9107030af9343a7e9d55e977d977e10952cde8ec6767ff44126484", ["-DUSE_BreezeIcons=OFF"]),
    ("kirigami", f"{KF_URL}/kirigami-{KF}.tar.xz",
     "2c92fcac6ba5361257920aa85b1395dac34b89932fffa3e471a546968d432e01", []),
    # Kirigami Addons requires it everywhere but Windows; only the Linux rehearsal builds it.
    *([] if sys.platform == "win32" else [
        ("kglobalaccel", f"{KF_URL}/kglobalaccel-{KF}.tar.xz",
         "dad730e76469485e4137ce57ca4f6b9868fd2dfa0be841792b5d85495930d283", ["-DWITH_X11=OFF"]),
    ]),
    ("kirigami-addons", "https://download.kde.org/stable/kirigami-addons/kirigami-addons-1.16.2.tar.xz",
     "71e5c4dcadfb73547450bae0f8bfe3688832045aa7a84e5b9027fe9d810a9673", []),
]

# Source fixes applied on every host after extraction, as (file, old text, new text).
PATCHES = {
    # The dark-icon generator copies symlinked icons with QFile::link, which on Windows writes a
    # shell shortcut under the .svg name; qrcAlias then fails to parse it as SVG. Make a real
    # symlink, as on Linux. Runners extract the tarball's symlinks as real links already.
    "breeze-icons": [
        ("tools/generate-symbolic-dark.cpp", "#include <QFile>\n",
         "#include <QFile>\n#include <filesystem>\n"),
        ("tools/generate-symbolic-dark.cpp",
         "QFile::link(inputFileInfo.absoluteDir().relativeFilePath(inputFileInfo.symLinkTarget()), outputFilePath);",
         "std::error_code error;\n"
         "                std::filesystem::create_symlink(\n"
         "                    QDir::toNativeSeparators(inputFileInfo.absoluteDir().relativeFilePath(inputFileInfo.symLinkTarget())).toStdU16String(),\n"
         "                    QDir::toNativeSeparators(outputFilePath).toStdU16String(), error);"),
    ],
}

COMMON = [
    "-DCMAKE_BUILD_TYPE=Release",
    "-DBUILD_TESTING=OFF",
    "-DBUILD_QCH=OFF",
    "-DBUILD_PYTHON_BINDINGS=OFF",
    "-DBUILD_DESIGNERPLUGIN=OFF",
    "-DUSE_DBUS=OFF",
    # One layout on every host, so staging never guesses KDEInstallDirs' platform defaults.
    "-DKDE_INSTALL_USE_QT_SYS_PATHS=OFF",
    "-DKDE_INSTALL_LIBDIR=lib",
    "-DKDE_INSTALL_DATAROOTDIR=share",
    "-DKDE_INSTALL_QMLDIR=qml",
    "-DKDE_INSTALL_QTPLUGINDIR=plugins",
]

# Java modules the core needs (jdeps over the core jars) plus TLS curves and locale data that are
# looked up at run time.
JAVA_MODULES = [
    "java.base", "java.instrument", "java.logging", "java.management", "java.xml",
    "jdk.unsupported", "jdk.crypto.ec", "jdk.localedata",
]


def run(*command, cwd=None):
    print("+", " ".join(str(c) for c in command), flush=True)
    subprocess.run([str(c) for c in command], cwd=cwd, check=True)


def fetch(url, sha256, downloads):
    target = downloads / url.rsplit("/", 1)[1]
    if not target.exists():
        with urllib.request.urlopen(url) as response, open(target.with_suffix(".part"), "wb") as out:
            shutil.copyfileobj(response, out)
        target.with_suffix(".part").replace(target)
    digest = hashlib.sha256(target.read_bytes()).hexdigest()
    if digest != sha256:
        target.unlink()
        sys.exit(f"{target.name}: SHA-256 {digest} does not match the pin")
    return target


def deps(args):
    prefix, work = args.prefix.resolve(), args.work.resolve()
    downloads = work / "downloads"
    downloads.mkdir(parents=True, exist_ok=True)
    extra = [a for a in args.cmake if a != "--"]
    prefix_path = ";".join([str(prefix)] + os.environ.get("CMAKE_PREFIX_PATH", "").split(os.pathsep))
    for name, url, sha256, options in PACKAGES:
        stamp = prefix / "stamps" / f"{name}-{sha256[:16]}"
        if stamp.exists():
            continue
        archive = fetch(url, sha256, downloads)
        source = work / "src" / archive.name.removesuffix(".tar.xz")
        shutil.rmtree(source, ignore_errors=True)
        with tarfile.open(archive) as tar:
            tar.extractall(source.parent, filter="data")
        for file, old, new in PATCHES.get(name, []):
            path = source / file
            text = path.read_text(encoding="utf-8")
            if old not in text:
                sys.exit(f"{name}: patch for {file} no longer applies")
            path.write_text(text.replace(old, new), encoding="utf-8")
        build = work / "build" / name
        shutil.rmtree(build, ignore_errors=True)
        run("cmake", "-S", source, "-B", build, "-G", "Ninja", f"-DCMAKE_INSTALL_PREFIX={prefix}",
            f"-DCMAKE_PREFIX_PATH={prefix_path}", *COMMON, *options, *extra)
        run("cmake", "--build", build, "--parallel")
        run("cmake", "--install", build)
        stamp.parent.mkdir(exist_ok=True)
        stamp.touch()


def copy_tree(source, target):
    shutil.copytree(source, target, symlinks=False, dirs_exist_ok=True)


def copy_icon_theme(source, target, parent=None):
    """Copies an icon theme as plain files, which the installer needs.

    File symlinks become copies. Directory symlinks (Breeze's `22@2x -> 22` scale folders) are
    skipped; Qt renders the SVGs at any scale. With `parent`, files identical to the parent theme's
    are left out because the theme inherits them (Breeze Dark only adds recolored icons).
    """
    for folder, dirs, files in os.walk(source):
        dirs[:] = [d for d in dirs if not os.path.islink(os.path.join(folder, d))]
        relative = Path(folder).relative_to(source)
        for name in files:
            path = Path(folder, name)
            if not path.exists():
                continue
            inherited = parent and (parent / relative / name).is_file()
            if inherited and filecmp.cmp(path, parent / relative / name, shallow=False):
                continue
            (target / relative).mkdir(parents=True, exist_ok=True)
            shutil.copyfile(path, target / relative / name)


def stage(args):
    out = args.out.resolve()
    if out.exists():
        shutil.rmtree(out)
    out.mkdir(parents=True)
    windows = sys.platform == "win32"
    exe = "wingmate-kde.exe" if windows else "wingmate-kde"

    # The app, from `cmake --install` so its translations come along.
    shutil.copy2(args.app / "bin" / exe, out / exe)
    copy_tree(args.app / "share" / "locale", out / "data" / "locale")

    # KDE Frameworks: libraries, QML modules, translations and the Breeze icon themes.
    if windows:
        for dll in sorted((args.kde / "bin").glob("*.dll")):
            if not dll.name.startswith("KF6BreezeIcons"):  # the themes ship as files instead
                shutil.copy2(dll, out)
    copy_tree(args.kde / "qml" / "org" / "kde", out / "qml" / "org" / "kde")
    # KDE runtime plugins (ki18n's transcript, Kirigami's platform), found under Qt's plugin path.
    copy_tree(args.kde / "plugins" / "kf6", out / "kf6")
    copy_tree(args.kde / "share" / "locale", out / "data" / "locale")
    icons = args.kde / "share" / "icons"
    copy_icon_theme(icons / "breeze", out / "icons" / "breeze")
    copy_icon_theme(icons / "breeze-dark", out / "icons" / "breeze-dark", parent=icons / "breeze")

    # The core: a jlink runtime and the order-prefixed jars with their classpath.txt.
    jlink = args.jdk / "bin" / ("jlink.exe" if windows else "jlink")
    run(jlink, "--add-modules", ",".join(JAVA_MODULES), "--strip-debug", "--no-header-files",
        "--no-man-pages", "--compress", "zip-6", "--output", out / "runtime")
    copy_tree(args.core, out / "core")

    if windows:
        # gettext's libintl and zlib, then Qt and the Qt modules, plugins and QML imports used by
        # the app and the KDE libraries.
        for dll in sorted((args.vcpkg / "bin").glob("*.dll")):
            shutil.copy2(dll, out)
        binaries = [out / exe] + sorted(out.glob("KF6*.dll"))
        # DesktopAppearance picks the Fluent style at run time, which no QML file imports, so the
        # import scan is told about it here (with its style library).
        hint = args.out.resolve().parent / "qml-style-hint"
        hint.mkdir(exist_ok=True)
        (hint / "Style.qml").write_text("import QtQuick\nimport QtQuick.Controls.FluentWinUI3\nItem {}\n")
        run("windeployqt", "--release", "--dir", out, "--qmldir", args.source / "qml", "--qmldir", hint,
            "--qmldir", args.kde / "qml", "--qmlimport", args.kde / "qml", *binaries)
        if not (out / "qml" / "QtQuick" / "Controls" / "FluentWinUI3").is_dir():
            sys.exit("windeployqt did not deploy the FluentWinUI3 style")
        # App-local Visual C++ runtime, so the package needs no separate redistributable.
        crt = Path(os.environ["VCToolsRedistDir"]) / "x64" / "Microsoft.VC143.CRT"
        for dll in sorted(crt.glob("*.dll")):
            shutil.copy2(dll, out)
    # Pin Qt's lookup to this folder: plugins in subfolders beside the executable (windeployqt's
    # layout), QML modules in qml/ and Qt's own translations in translations/.
    (out / "qt.conf").write_text("[Paths]\nPrefix = .\nPlugins = .\nQmlImports = qml\nTranslations = translations\n")
    shutil.copy2(args.source.parent / "LICENSE", out / "LICENSE.txt")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    d = commands.add_parser("deps", help="build the pinned KDE Frameworks")
    d.add_argument("--prefix", type=Path, required=True)
    d.add_argument("--work", type=Path, required=True)
    d.add_argument("cmake", nargs=argparse.REMAINDER, help="extra CMake arguments after --")
    s = commands.add_parser("stage", help="lay out the app folder for the installer")
    s.add_argument("--app", type=Path, required=True, help="`cmake --install` prefix of the app")
    s.add_argument("--kde", type=Path, required=True, help="prefix from the deps command")
    s.add_argument("--vcpkg", type=Path, help="vcpkg installed/<triplet> folder (Windows)")
    s.add_argument("--jdk", type=Path, required=True, help="JDK 21 used for jlink")
    s.add_argument("--core", type=Path, required=True, help="output of :linuxApp:bindings:desktopJvmBundle")
    s.add_argument("--out", type=Path, required=True)
    s.add_argument("--source", type=Path, default=Path(__file__).resolve().parents[2],
                   help="linuxApp source folder")
    args = parser.parse_args()
    deps(args) if args.command == "deps" else stage(args)


if __name__ == "__main__":
    main()
