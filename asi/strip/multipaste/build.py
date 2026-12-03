"""Create the consecutive clipboard-paste update from the original signed 0.33 APK."""
import argparse
import hashlib
from pathlib import Path
import re
import shutil
import struct
import sys
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[1]))
from update_apk import package_update, run

BASE = "52573b2228469b090bf614194beebce0c9cea1f548fdf6baa4a41e8605bfa5a2"
ARGS = "(Landroid/view/View;Lfku;Lqqq;"
OLD = ".method public final f" + ARGS + ")V"
CORE = ".method private final asiCommit" + ARGS + "Z)Z"


def once(value, old, new):
    if value.count(old) != 1:
        raise ValueError(f"Unexpected contents near {old!r}")
    return value.replace(old, new)


def service(code):
    code = once(code, "# instance fields", "# instance fields\n.field public asiBatch:LImageTrail$Batch;")
    start = code.index(OLD)
    end = code.index(".end method", start)
    original = code[start:end]
    core = once(original, OLD, CORE)
    for index, reg in enumerate(("p1", "p2")):
        call = f"    invoke-virtual {{p0, {reg}}}, Lfks;->d(I)V"
        core = once(core, call, f"    if-nez p4, :asi_kept_{index}\n{call}\n    :asi_kept_{index}")
    if core.count("    return-void") != 2:
        raise ValueError("Unexpected image commit return paths")
    core = core.replace("    return-void", "    const/4 p4, 0x0\n    return p4", 1)
    insert = "    invoke-static/range {v0 .. v5}, Lfmx;->i(Ljava/util/function/Function;Landroid/content/Context;Landroid/view/inputmethod/EditorInfo;Ljava/lang/String;Lj$/time/Instant;Lpxf;)Z"
    core = once(core, insert, insert + """
    move-result v6
    if-eqz p4, :asi_native_tracking
    if-eqz v6, :asi_done
    goto :asi_telemetry
    :asi_native_tracking""")
    track = "    invoke-static {v1, v2, v3}, Lfks;->v(Landroid/content/Context;J)V"
    core = once(core, track, track + "\n    :asi_telemetry")
    # v6 is free after the dispatch except as the high half of an earlier wide
    # value before it. The legacy wrapper ignores the boolean result.
    core = once(core, "    return-void", "    :asi_done\n    return v6")
    def wrapper(name, managed):
        signature = ARGS + (")Z" if managed else ")V")
        result = "move-result v0\n    return v0" if managed else "return-void"
        return f""".method public final {name}{signature}
    .locals 1
    const/4 v0, {int(managed)}
    invoke-direct {{p0, p1, p2, p3, v0}}, Lfks;->asiCommit{ARGS}Z)Z
    {result}
.end method

"""
    code = code[:start] + wrapper("f", False) + wrapper("asiInsert", True) + core + code[end:]
    sig = ".method public final d(I)V\n    .locals 5"
    code = once(code, sig, sig + "\n    const/4 v0, 0x0\n    iput-object v0, p0, Lfks;->asiBatch:LImageTrail$Batch;")
    sig = ".method final r(Lobr;Loyg;Landroid/view/inputmethod/EditorInfo;Z)V\n    .locals 0"
    code = once(code, sig, sig + "\n    invoke-static {p0, p3}, LImageTrail;->bindEditor(Lfks;Landroid/view/inputmethod/EditorInfo;)V")
    sig = ".method private final w()Z\n    .locals 12"
    return once(code, sig, sig + "\n    invoke-static {p0}, LImageTrail;->checkAnchor(Lfks;)V")


def build(a):
    with a.base.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != BASE:
            raise ValueError("Expected the original signed Gboard ASI 0.33 APK")
    if a.out.exists():
        raise ValueError("Choose a fresh output path")
    with tempfile.TemporaryDirectory() as temp, zipfile.ZipFile(a.base) as base:
        work = Path(temp)
        classes = work / "classes"
        classes.mkdir()
        abi = work / "StripAbi.java"
        shutil.copyfile(HERE / "StripAbi.java.stub", abi)
        compiler = ["java", "-jar", a.ecj] if a.ecj else ["javac"]
        run(*compiler, "-source", "8", "-target", "8", "-proc:none", "-classpath", a.android_jar, "-d", classes,
            HERE / "ImageTrail.java", HERE.parent / "TypingControls.java", abi)
        jar = work / "strip.jar"
        with zipfile.ZipFile(jar, "w") as out:
            for stem in ("ImageTrail", "TypingControls"):
                for file in sorted(classes.glob(stem + "*.class")):
                    out.write(file, file.name)
        bridge = work / "bridge.zip"
        run(a.tools / "d8", "--min-api", "29", "--lib", a.android_jar, "--classpath", classes, "--output", bridge, jar)
        initial, decoded, patched = work / "host.zip", work / "host", work / "patched.zip"
        with zipfile.ZipFile(initial, "w") as mini:
            mini.writestr("classes.dex", base.read("classes2.dex"))
        tool = ["java", "-Xmx1400m", "-jar", a.apktool]
        run(*tool, "d", "-r", "-j", "2", "-o", decoded, initial)
        host = decoded / "smali/fks.smali"
        host.write_text(service(host.read_text()))
        dismiss = decoded / "smali/ith.smali"
        dismiss.write_text(once(dismiss.read_text(), "    invoke-virtual {p0, p1}, Lfks;->d(I)V",
                                "    invoke-static {p0}, LImageTrail;->dismissed(Lfks;)V"))
        run(*tool, "b", "-j", "2", "-o", patched, decoded)
        with zipfile.ZipFile(patched, "a") as combo, zipfile.ZipFile(bridge) as extra:
            combo.writestr("classes2.dex", extra.read("classes.dex"))
        manifest = once(base.read("AndroidManifest.xml"), struct.pack("<HBBI", 8, 0, 16, 176071802),
                        struct.pack("<HBBI", 8, 0, 16, 176071803))
        manifest = once(manifest, "18.6.3-asi0.33".encode("utf-16le"), "18.6.3-asi0.34".encode("utf-16le"))
        package_update(a, work, base, patched, manifest, {"classes2.dex": "classes.dex","classes14.dex": "classes2.dex"})


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for flag in ("base", "out", "tools", "apktool", "keystore", "android-jar"):
        parser.add_argument("--" + flag, type=Path, required=True)
    parser.add_argument("--ecj", type=Path)
    build(parser.parse_args())
