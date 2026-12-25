#!/usr/bin/env python3
# SPDX-License-Identifier: MPL-2.0
# Copyright (c) Legitimate LLC.
"""Stage, relocate, and sign the Mach-O objects in a jpackage macOS image."""
import argparse
import json
from pathlib import Path
import platform
import plistlib
import re
import shutil
import struct
import subprocess
import sys
import uuid
from zipfile import ZipFile


# The launcher's options say where these are (package-macos.sh).
JAR_LIBRARIES = ("libjnidispatch.jnilib", "libskiko-macos-arm64.dylib" if platform.machine() == "arm64" else "libskiko-macos-x64.dylib")


# Under macOS's own question, which speaks the computer's language and not the one chosen in the app.
WHY_THE_NETWORK = "Pictureshow finds your Jellyfin server and your other devices with Pictureshow on this network."


def write_languages(contents, info):
    """Every language of the app (spec/words/po), so that the system's questions and panels come in it too."""
    root = Path(__file__).resolve().parents[3]
    sys.path.insert(0, str(root / "tools"))
    from words import po
    why = {"en": WHY_THE_NETWORK}
    for path in sorted((root / "spec/words/po").glob("*.po")):
        said = next((forms[0] for _, sentence, _, forms, fuzzy in po(path) if sentence == WHY_THE_NETWORK and not fuzzy), "")
        why[path.stem] = said or WHY_THE_NETWORK
    info["CFBundleDevelopmentRegion"] = "en"
    info["CFBundleLocalizations"] = list(why)
    info["NSLocalNetworkUsageDescription"] = WHY_THE_NETWORK
    for language, sentence in why.items():
        folder = contents / "Resources" / f"{language}.lproj"
        folder.mkdir()
        (folder / "InfoPlist.strings").write_bytes(plistlib.dumps({"NSLocalNetworkUsageDescription": sentence}))


def run(*args):
    return subprocess.check_output(args, encoding="utf-8")


def sign(path, identity, entitlements=None):
    args = ["codesign", "--force", "--sign", identity, "--options", "runtime"]
    args += ["--timestamp"] if identity != "-" else ["--timestamp=none"]
    if entitlements:
        args += ["--entitlements", str(entitlements)]
    run(*args, str(path))


def mach_kind(header):
    magic = header[:4]
    if magic in {b"\xce\xfa\xed\xfe", b"\xcf\xfa\xed\xfe", b"\xfe\xed\xfa\xce", b"\xfe\xed\xfa\xcf"}:
        return "thin"
    if magic in {b"\xca\xfe\xba\xbe", b"\xca\xfe\xba\xbf", b"\xbe\xba\xfe\xca", b"\xbf\xba\xfe\xca"} and len(header) >= 8:
        order = "big" if magic[:2] == b"\xca\xfe" else "little"
        # Java class files share the fat magic but the next four bytes are a class version.
        if 0 < int.from_bytes(header[4:8], order) <= 32:
            return "fat"
    return None


def is_mach(path):
    with path.open("rb") as file:
        return mach_kind(file.read(8)) is not None


def set_launcher_uuid(launcher, bundle_id, receipt):
    data = bytearray(launcher.read_bytes())
    if data[:4] != b"\xcf\xfa\xed\xfe":
        raise ValueError("Expected the stock, little-endian, single-architecture jpackage launcher")
    stock = run("dwarfdump", "--uuid", str(launcher))
    count = struct.unpack_from("<I", data, 16)[0]
    offset = 32
    offsets = []
    for _ in range(count):
        command, size = struct.unpack_from("<II", data, offset)
        if size < 8 or offset + size > len(data):
            raise ValueError("Invalid jpackage launcher load command")
        if command == 0x1B and size == 24:
            offsets.append(offset + 8)
        offset += size
    if len(offsets) != 1:
        raise ValueError("Expected exactly one LC_UUID in jpackage launcher")
    start = offsets[0]
    original = uuid.UUID(bytes=bytes(data[start:start + 16]))
    replacement = uuid.uuid5(uuid.NAMESPACE_URL, f"macos:{bundle_id}:{original}")
    data[start:start + 16] = replacement.bytes
    launcher.write_bytes(data)
    patched = run("dwarfdump", "--uuid", str(launcher))
    if str(replacement).upper() not in patched.upper() or patched == stock:
        raise ValueError("dwarfdump did not confirm the replacement launch UUID")
    receipt.write_text(f"Stock {stock.split(' (')[0]}\nPictureshow {patched.split(' (')[0]}\n")


def load_commands(path):
    output = run("otool", "-arch", "all", "-l", str(path))
    commands = dict()
    kind = None
    for line in output.splitlines():
        match = re.fullmatch(r"\s+cmd (LC_\w+)", line)
        if match:
            kind = match[1]
        match = re.fullmatch(r"\s+(?:name|path) (.+) \(offset \d+\)", line)
        if match and kind:
            commands.setdefault(kind, set()).add(match[1])
    return commands


DEPENDENCIES = {"LC_LOAD_DYLIB", "LC_LOAD_WEAK_DYLIB", "LC_REEXPORT_DYLIB", "LC_LAZY_LOAD_DYLIB", "LC_LOAD_UPWARD_DYLIB"}


def system_path(path):
    return path.startswith(("/usr/lib/", "/System/"))


def stage_player(native, destination):
    prefix = native / "prefix/lib"
    destination.mkdir()
    pending = [prefix / "libmpv.dylib", native / "libpictureshow_layer.dylib", native / "libpictureshow_window.dylib"]
    staged = {}
    while pending:
        source = pending.pop().resolve(strict=True)
        if source in staged:
            continue
        commands = load_commands(source)
        name, = {Path(install_id).name for install_id in commands["LC_ID_DYLIB"]}
        installed = destination / name
        if installed.exists():
            raise ValueError(f"Duplicate player install name {name}")
        shutil.copy2(source, installed)
        installed.chmod(0o755)
        staged[source] = installed
        args = ["-id", f"@rpath/{name}"]
        for rpath in sorted(commands.get("LC_RPATH", ())):
            if rpath.startswith("/"):
                args += ["-delete_rpath", rpath]
        for kind in sorted(DEPENDENCIES & commands.keys()):
            for dependency in sorted(commands[kind]):
                if system_path(dependency):
                    continue
                candidate = (prefix / Path(dependency).name).resolve(strict=True)
                if candidate.parent != prefix.resolve():
                    raise ValueError(f"Unpinned player dependency {dependency}")
                pending.append(candidate)
                candidate_ids = load_commands(candidate)["LC_ID_DYLIB"]
                basename, = {Path(install_id).name for install_id in candidate_ids}
                args += ["-change", dependency, f"@loader_path/{basename}"]
        run("install_name_tool", *args, str(installed))
    mpv = staged[(prefix / "libmpv.dylib").resolve()]
    if mpv.name != "libmpv.dylib":
        (destination / "libmpv.dylib").symlink_to(mpv.name)
    return sorted(path.name for path in staged.values())


def audit_mach(path, bundle, origins, output):
    commands = load_commands(path)
    anchors = {
        "@loader_path": path.parent,
        "@executable_path": bundle / "Contents/MacOS",
    }

    def bundled(file):
        return file.is_file() and file.resolve().is_relative_to(bundle.resolve())

    for kind in DEPENDENCIES | {"LC_ID_DYLIB", "LC_RPATH", "LC_LOAD_DYLINKER"}:
        for name in commands.get(kind, ()):
            relative = name.startswith(("@rpath/", "@loader_path/", "@executable_path/"))
            if not system_path(name) and not relative and not (kind == "LC_RPATH" and name in anchors):
                raise ValueError(f"{origins}: {kind} contains external path {name}")
    runpaths = []
    for rpath in commands.get("LC_RPATH", ()):
        anchor, _, suffix = rpath.partition("/")
        if anchor in anchors:
            runpaths.append(anchors[anchor] / suffix)
    for kind in DEPENDENCIES:
        for name in commands.get(kind, ()):
            anchor, _, relative = name.partition("/")
            if anchor in anchors and not bundled(anchors[anchor] / relative):
                raise ValueError(f"{origins}: missing {name}")
            if anchor == "@rpath" and not any(bundled(directory / relative) for directory in runpaths):
                raise ValueError(f"{origins}: could not resolve {name} from its runpath")
    linked = run("otool", "-arch", "all", "-L", str(path)).splitlines()
    output.append(f"{origins}:\n" + "\n".join(line for line in linked if line.startswith("\t")))


def relocate_hotspot_dependencies(runtime):
    libraries = runtime / "Contents/Home/lib"
    hotspot = libraries / "server/libjvm.dylib"
    if not hotspot.is_file():
        raise ValueError("The packaged Java runtime is missing its HotSpot library")
    for library in sorted(libraries.glob("*.dylib")):
        commands = load_commands(library)
        if any("@rpath/libjvm.dylib" in commands.get(kind, ()) for kind in DEPENDENCIES):
            # The stock launcher loads HotSpot first. Express that bundled
            # dependency directly so it also resolves in an isolated audit.
            run("install_name_tool", "-change", "@rpath/libjvm.dylib",
                "@loader_path/server/libjvm.dylib", str(library))


def foreign_native(header, name):
    return header.startswith((b"\x7fELF", b"MZ", b"!<arch>\n")) and name.lower().endswith(
        (".dll", ".so", ".a", ".jnilib", ".exe")
    )


def take_libraries(jar, destination):
    """Move the libraries out of a JAR and into the app, where they are signed with it and load as they are. What an app in Apple's
    sandbox unpacks for itself is quarantined, and macOS then holds the app at its first library."""
    with ZipFile(jar) as archive:
        gone = set()
        for entry in archive.infolist():
            if entry.is_dir():
                continue
            with archive.open(entry) as stream:
                header = stream.read(8)
            if foreign_native(header, entry.filename):
                gone.add(entry.filename)
            elif mach_kind(header):
                gone |= {entry.filename, f"{entry.filename}.sha256"}
                native = destination / Path(entry.filename).name
                if native.exists():
                    raise ValueError(f"Two libraries are named {native.name}")
                native.write_bytes(archive.read(entry))
                native.chmod(0o755)
                if subprocess.run(["lipo", "-verify_arch", run("uname", "-m").strip(), str(native)],
                                  stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode:
                    native.unlink()
                    continue
                if native.name not in JAR_LIBRARIES:
                    raise ValueError(f"{jar.name}: nothing tells the app where {native.name} is")
                ids = load_commands(native).get("LC_ID_DYLIB", ())
                if ids and ids != {f"@rpath/{native.name}"}:
                    run("install_name_tool", "-id", f"@rpath/{native.name}", str(native))
        if not gone:
            return
        staged = jar.with_suffix(".staged")
        with ZipFile(staged, "w") as replacement:
            for entry in archive.infolist():
                signature = re.fullmatch(r"META-INF/(?:[^/]+\.(?:SF|RSA|DSA|EC)|SIG-[^/]+)", entry.filename, re.IGNORECASE)
                if entry.filename not in gone and not signature:
                    replacement.writestr(entry, archive.read(entry))
    shutil.move(staged, jar)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("app", type=Path)
    parser.add_argument("native", type=Path)
    parser.add_argument("evidence", type=Path)
    parser.add_argument("--identity", required=True)
    parser.add_argument("--entitlements", required=True, type=Path)
    parser.add_argument("--version", required=True)
    parser.add_argument("--build", required=True)
    parser.add_argument("--store-bridge", type=Path)
    args = parser.parse_args()
    contents = args.app / "Contents"
    plist = contents / "Info.plist"
    info = plistlib.loads(plist.read_bytes())
    # jpackage takes no version that begins with 0, so it was given 1.0 and the real one is written here.
    config = contents / "app" / "Pictureshow.cfg"
    text = config.read_text()
    if text.count("-Djpackage.app-version=1.0\n") != 1:
        raise ValueError("Expected jpackage's version once in the launcher configuration")
    config.write_text(text.replace("-Djpackage.app-version=1.0\n", f"-Djpackage.app-version={args.version}\n"))
    info.update(
        CFBundleShortVersionString=args.version,
        CFBundleVersion=args.build,
        LSApplicationCategoryType="public.app-category.entertainment",
        LSMinimumSystemVersion="15.0",
        NSHumanReadableCopyright="Copyright © Legitimate LLC.",
    )
    write_languages(contents, info)
    plist.write_bytes(plistlib.dumps(info))
    launcher = contents / "MacOS" / info["CFBundleExecutable"]
    set_launcher_uuid(launcher, info["CFBundleIdentifier"], args.evidence / "launcher-uuid.txt")
    players = stage_player(args.native, contents / "Frameworks")
    spawn_helper = contents / "runtime" / "Contents" / "Home" / "lib" / "jspawnhelper"
    spawn_entitlements = None
    if args.store_bridge:
        shutil.copy2(args.store_bridge, contents / "Frameworks" / args.store_bridge.name)
        if not spawn_helper.is_file():
            raise ValueError("The Mac App Store runtime is missing Java's process launcher")
        spawn_entitlements = Path(__file__).with_name("app-store-helper.entitlements")
    relocate_hotspot_dependencies(contents / "runtime")
    (args.evidence / "player-libraries.json").write_text(json.dumps(players, indent=2) + "\n")
    output = []
    for jar in sorted((contents / "app").glob("*.jar")):
        take_libraries(jar, contents / "Frameworks")
    missing = [name for name in JAR_LIBRARIES if not (contents / "Frameworks" / name).is_file()]
    if missing:
        raise ValueError(f"Expected in the JARs: {missing}")
    for path in sorted(contents.rglob("*")):
        if path.is_file() and not path.is_symlink() and is_mach(path):
            audit_mach(path, args.app, str(path.relative_to(args.app)), output)
            if path != launcher:
                sign(path, args.identity, spawn_entitlements if path == spawn_helper else None)
    (args.evidence / "otool-dependencies.txt").write_text("\n\n".join(output) + "\n")
    sign(contents / "runtime", args.identity)
    sign(args.app, args.identity, args.entitlements)
    run("codesign", "--verify", "--deep", "--strict", str(args.app))


if __name__ == "__main__":
    main()
