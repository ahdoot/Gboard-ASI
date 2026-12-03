"""Build the recent-image suggestion strip and quieter toolbar over signed 0.32."""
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
sys.path.insert(0, str(HERE.parent))
from update_apk import package_update, run

BASE_SHA = "e7476bc2851aeb96633eeb65dffad554ef0187e14383de1d3b055fc69f7dfe25"


def once(text, old, new):
    if text.count(old) != 1:
        raise ValueError(f"Expected one match for {old!r}")
    return text.replace(old, new)


def prepend(code, signature, body):
    anchor = re.search(r"^" + re.escape(signature) + r"\n    \.locals [0-9]+", code, flags=re.M)
    if not anchor:
        raise ValueError(signature)
    return once(code, anchor[0], anchor[0] + "\n" + body)


def patch(root):
    def change(name, edit):
        path, = root.glob(f"smali*/{name}.smali")
        path.write_text(edit(path.read_text()))

    # Both direct registration and replay into persisted holders use these paths.
    def control_guard(item, notify):
        return f"""    move-object/from16 v0, {item}
    iget-object v0, v0, Lmng;->b:Ljava/lang/String;
    invoke-static {{v0}}, LTypingControls;->hide(Ljava/lang/String;)Z
    move-result v0
    if-eqz v0, :asi_register
    move/from16 v0, {notify}
    if-eqz v0, :asi_skip
    const/4 v0, 0x0
    move/16 {notify}, v0
    invoke-virtual/range {{{item} .. {notify}}}, Lmng;->i(Z)V
    :asi_skip
    return-void
    :asi_register"""

    change("mqp", lambda code: prepend(code, ".method public final t(ILmng;Z)V", control_guard("p2", "p3")))
    for controller in ("mqk", "ncw", "mmh", "jwp"):
        change(controller, lambda code: prepend(code, ".method public final g(Lmng;Z)V", control_guard("p1", "p2")))
    change("qou", lambda code: prepend(code, ".method public final am(Ljava/lang/String;ZZ)Z", """    invoke-static {p1}, LTypingControls;->hiddenPreference(Ljava/lang/String;)Z
    move-result v0
    if-eqz v0, :asi_pref_read
    const/4 v0, 0x0
    return v0
    :asi_pref_read"""))

    def no_warmup(code, field):
        start = "    sget-object p1, " + field
        pattern = re.escape(start) + r"(?:\s|\.line \d+)+invoke-interface \{p1\}, Lodr;->g\(\)Ljava/lang/Object;(?:\s|\.line \d+)+move-result-object p1(?:\s|\.line \d+)+check-cast p1, Ljava/lang/Boolean;(?:\s|\.line \d+)+invoke-virtual \{p1\}, Ljava/lang/Boolean;->booleanValue\(\)Z(?:\s|\.line \d+)+move-result p1"
        result, count = re.subn(pattern, "    const/4 p1, 0x0", code)
        if count != 1:
            raise ValueError("Unexpected prewarm gate " + field)
        return result

    change("jbr", lambda code: no_warmup(code, "Ljba;->a:Lodr;"))
    change("izz", lambda code: no_warmup(code, "Lghm;->o:Lodr;"))

    change("fku", lambda code: code + """
.method public final asiTimestamp()J
    .locals 2
    iget-object v0, p0, Lfku;->e:Lj$/time/Instant;
    invoke-virtual {v0}, Lj$/time/Instant;->toEpochMilli()J
    move-result-wide v0
    return-wide v0
.end method
""")
    anchor = "    :goto_e\n    if-eqz v6, :cond_18"
    change("fks", lambda code: once(code, anchor, anchor + """
    invoke-static {v6, v1, v2, v3}, LImageTrail;->wrap(Landroid/view/View;Lfks;Lfku;Lpvp;)Landroid/view/View;
    move-result-object v6"""))


def build(a):
    with a.base.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != BASE_SHA:
            raise ValueError("Expected signed Gboard ASI 0.32")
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
            HERE / "TypingControls.java", HERE / "ImageTrail.java", abi)
        jar = work / "strip.jar"
        with zipfile.ZipFile(jar, "w") as out:
            for name in ["TypingControls", "ImageTrail"]:
                for item in sorted(classes.glob(name + "*.class")):
                    out.write(item, item.name)
        run(a.tools / "d8", "--min-api", "29", "--lib", a.android_jar, "--classpath", classes, "--output", work, jar)
        mapping = {"classes2.dex": "classes.dex", "classes3.dex": "classes2.dex"}
        initial = work / "input.zip"
        with zipfile.ZipFile(initial, "w") as mini:
            for source, target in mapping.items():
                mini.writestr(target, base.read(source))
        apktool = ["java", "-Xmx1400m", "-jar", a.apktool]
        decoded, patched = work / "decoded", work / "patched.zip"
        run(*apktool, "d", "-j", "2", "-r", "-o", decoded, initial)
        patch(decoded)
        run(*apktool, "b", "-j", "2", "-o", patched, decoded)
        manifest = once(base.read("AndroidManifest.xml"), struct.pack("<HBBI", 8, 0, 16, 176071801),
                        struct.pack("<HBBI", 8, 0, 16, 176071802))
        manifest = once(manifest, "18.6.3-asi0.32".encode("utf-16le"), "18.6.3-asi0.33".encode("utf-16le"))
        package_update(a, work, base, patched, manifest, mapping, "classes14.dex")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for flag in ("base", "out", "tools", "apktool", "keystore", "android-jar"):
        parser.add_argument("--" + flag, type=Path, required=True)
    parser.add_argument("--ecj", type=Path)
    build(parser.parse_args())
