"""Add ordered tap-only completions to the signed 0.30 APK, retaining its private vocabulary."""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import struct
import tempfile
import zipfile

from build import EDITOR, LATIN, compile_vocabulary, method, once, package_update, run

BASE = "364d4d449e365df85510181f63a11f4a7f10478b980455fcbbaca0d08601cf01"
HOST = f"L{LATIN};"


def patch_empty_pages(file):
    refresh = f"    invoke-direct/range {{p0 .. p0}}, {HOST}->asiRefreshEmail()Z"
    def page(code):
        code = once(code, "    :cond_c\n    :goto_3", f"""    :cond_c
{refresh}
    move-result v3
    if-eqz v3, :goto_3
    return-void
    :goto_3""")
        # The native page can be empty while a fresh decoder batch is pending.
        return once(code, "    :cond_7\n", f"""    :cond_7
    if-eqz v4, :asi_defer
    iget-object v5, p0, {HOST}->G:{EDITOR}
    iget-object v3, p0, {HOST}->D:Loqw;
    invoke-static {{v5, v3, v1}}, LAsiVocabulary;->showPins({EDITOR}Loqw;Z)Z
    move-result v3
    if-eqz v3, :asi_defer
    return-void
    :asi_defer
""")
    method(file, ".method public final l(IZ)V", page)
    method(file, ".method public final fE(Lowv;IIII)V", lambda code:
           once(code, "    :goto_c\n    return-void", f"    :goto_c\n{refresh}\n    return-void"))
    code = once(file.read_text(), "# instance fields", "# instance fields\n.field private asiDomainVisible:Z")
    # For address fields without an active decoder, follow edits directly. Leave app
    # completions, special candidate modes and unrelated editors to their native handlers.
    file.write_text(code + f"""
.method private asiRefreshEmail()Z
    .locals 4
    iget-object v0, p0, {HOST}->G:{EDITOR}
    invoke-static {{v0}}, LAsiVocabulary;->emailField({EDITOR})Z
    move-result v1
    if-eqz v1, :native
    iget-boolean v1, p0, {HOST}->e:Z
    if-nez v1, :native
    iget-object v1, p0, {HOST}->b:Lhzz;
    iget-boolean v1, v1, Loqc;->f:Z
    if-nez v1, :native
    iget-object v1, p0, {HOST}->R:Loth;
    iget-boolean v1, v1, Loth;->a:Z
    if-nez v1, :native
    iget-object v1, p0, {HOST}->y:Lrfl;
    invoke-virtual {{v1}}, Lrfl;->d()Z
    move-result v1
    if-nez v1, :native
    iget-boolean v1, p0, Lcom/google/android/libraries/inputmethod/ime/AbstractIme;->I:Z
    if-eqz v1, :domain
    invoke-direct {{p0}}, {HOST}->ab()Z
    move-result v1
    if-nez v1, :native
    :domain
    iget-boolean v2, p0, {HOST}->asiDomainVisible:Z
    iget-object v3, p0, {HOST}->D:Loqw;
    invoke-static {{v0, v3, v2}}, LAsiVocabulary;->showPins({EDITOR}Loqw;Z)Z
    move-result v1
    iput-boolean v1, p0, {HOST}->asiDomainVisible:Z
    return v1
    :native
    const/4 v1, 0x0
    iput-boolean v1, p0, {HOST}->asiDomainVisible:Z
    return v1
.end method
""")


def build(a):
    with a.base.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != BASE:
            raise ValueError("Expected signed 0.30")
    if a.out.exists() or not os.environ.get("ASI_KS_PASS"):
        raise ValueError("Use a fresh output and the existing signing credentials")
    if not (a.domain.isascii() and a.domain.isalpha() and 3 <= len(a.domain) <= 63
            and a.domain == a.domain.lower()):
        raise ValueError("The first pick must be a lowercase domain label")
    terms = [a.domain, *a.also]
    if (len(set(terms)) != len(terms) or any(not t.isascii() or not t.isalpha()
            or len(t) > 64 or t[:3].lower() != a.domain[:3] for t in terms)):
        raise ValueError("Provide distinct words sharing the same three-letter prefix")

    with tempfile.TemporaryDirectory() as tmp, zipfile.ZipFile(a.base) as base:
        work = Path(tmp)
        apktool = ["java", "-Xmx1600m", "-jar", a.apktool]
        def decode(name, dex):
            source = work / (name + ".zip")
            with zipfile.ZipFile(source, "w") as z:
                z.writestr("classes.dex", dex)
            dest = work / name
            run(*apktool, "d", "-r", "-j", "3", "-o", dest, source)
            return dest

        compile_vocabulary(a, work, terms, preserve_terms=True)
        bridge = decode("bridge", (work / "classes.dex").read_bytes())
        old = decode("old", base.read("classes12.dex"))
        shutil.copyfile(old / "smali/ApprovedTerms.smali", bridge / "smali/ApprovedTerms.smali")
        keyboard = decode("keyboard", base.read("classes2.dex"))
        patch_empty_pages(keyboard / "smali" / (LATIN + ".smali"))
        patch = work / "changes.zip"
        with zipfile.ZipFile(patch, "w") as z:
            for directory, dst in ((bridge, "classes12.dex"), (keyboard, "classes2.dex")):
                output = work / (dst + ".zip")
                run(*apktool, "b", "-j", "3", "-o", output, directory)
                with zipfile.ZipFile(output) as built:
                    z.writestr(dst, built.read("classes.dex"))
        manifest = once(base.read("AndroidManifest.xml"), struct.pack("<HBBI", 8, 0, 16, 176071799),
                        struct.pack("<HBBI", 8, 0, 16, 176071800))
        manifest = once(manifest, "18.6.3-asi0.30".encode("utf-16le"), "18.6.3-asi0.31".encode("utf-16le"))
        package_update(a, work, base, patch, manifest, {n: n for n in ("classes2.dex", "classes12.dex")})


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for flag in ("base", "tools", "android-jar", "apktool", "keystore", "out"):
        parser.add_argument("--" + flag, type=Path, required=True)
    parser.add_argument("--ecj", type=Path)
    parser.add_argument("--domain", required=True)
    parser.add_argument("--also", nargs="+", required=True)
    build(parser.parse_args())
