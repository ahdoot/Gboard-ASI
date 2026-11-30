"""Build 0.26 from a signed 0.25 APK and a private UTF-8 file with one term per line."""
import argparse
import hashlib
import json
import os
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

BASE_SHA = "6298f5f380209d592db2f8209e83373215f90e1ffcf25899488df3ac90762933"
LATIN = "com/google/android/apps/inputmethod/libs/latin5/LatinIme"
EDITOR = "Landroid/view/inputmethod/EditorInfo;"
LIST = "Ljava/util/List;"


def once(text, old, new):
    if text.count(old) != 1:
        raise ValueError(f"Expected exactly one base match: {old!r}")
    return text.replace(old, new)


def method(path, signature, change):
    code = path.read_text()
    start = code.index(signature)
    end = code.index(".end method", start)
    path.write_text(code[:start] + change(code[start:end]) + code[end:])


def patch(root):
    # Tag a slice inside the native paginator, with its actual pre-fetch offset.
    def page(code):
        code = once(code, "    new-instance v0, Ljava/util/ArrayList;", "")
        ctor = "    invoke-direct {v0, p1}, Ljava/util/ArrayList;-><init>(Ljava/util/Collection;)V"
        return once(code, ctor, f"    invoke-static {{p1, v1}}, LAsiVocabulary;->page({LIST}I)Ljava/util/ArrayList;\n    move-result-object v0")

    method(root / "fwv.smali", ".method public final declared-synchronized b(I)Ljava/util/List;", page)
    latin = root / (LATIN + ".smali")

    def display(code):
        code = once(code, ".locals 4", ".locals 6")
        fetch = f"    invoke-virtual {{v3, p1}}, Lfwv;->b(I){LIST}"
        match = re.search(re.escape(fetch) + r'(?:\s|\.line \d+)+move-result-object p1', code)
        if not match:
            raise ValueError("Candidate page fetch missing")
        code = once(code, match[0], match[0] + f"\n    invoke-static {{p1}}, LAsiVocabulary;->first({LIST})Z\n    move-result v4")
        code = once(code, "    :cond_a\n", f"    :cond_a\n    iget-object v5, p0, L{LATIN};->G:{EDITOR}\n")
        call = f"    invoke-interface {{p0, p1, p2, v0}}, Loqw;->a({LIST}Loqg;Z)V"
        # Gboard has already chosen its highlighted candidate p2 from its original
        # list. Only the display list is replaced, on the normal first page.
        return once(code, call, f"""    if-eqz v4, :asi_present
    invoke-static {{p1, p2, v5, p0}}, LAsiVocabulary;->offer({LIST}Loqg;{EDITOR}Loqw;){LIST}
    move-result-object p1
    :asi_present
{call}""")

    method(latin, ".method public final l(IZ)V", display)

    def tap(code):
        return once(code, ".locals 12", f""".locals 12
    invoke-static {{p1}}, LAsiVocabulary;->isChoice(Loqg;)Z
    move-result v0
    if-eqz v0, :asi_native_pick
    if-eqz p2, :asi_pick_done
    iget-boolean v0, p0, L{LATIN};->e:Z
    if-nez v0, :asi_pick_done
    iget-object v0, p0, L{LATIN};->G:{EDITOR}
    iget-object v1, p0, L{LATIN};->D:Loqw;
    invoke-static {{p1, v0, v1}}, LAsiVocabulary;->replacement(Loqg;{EDITOR}Loqw;)Lpvx;
    move-result-object v0
    if-eqz v0, :asi_pick_done
    const-wide/16 v1, 0x0
    invoke-virtual {{p0, v0, v1, v2}}, L{LATIN};->G(Lpvx;J)V
    :asi_pick_done
    return-void
    :asi_native_pick""")

    method(latin, ".method public final t(Loqg;Z)V", tap)
    # Do not forward display-only tokens to the reading/inline/forget handlers.
    def native_only(code):
        return re.sub(r"    \.locals \d+", lambda m: m[0] + """
    invoke-static/range {p1 .. p1}, LAsiVocabulary;->isChoice(Loqg;)Z
    move-result v0
    if-eqz v0, :asi_native
    return-void
    :asi_native""", code, count=1)

    for signature in ("s(Loqg;Z)V", "fv(Loqg;)V", "fG(Loqg;I)V"):
        method(latin, ".method public final " + signature, native_only)


def terms_source(path):
    terms = path.read_text(encoding="utf-8").splitlines()
    if not terms or len({t.casefold() for t in terms}) != len(terms):
        raise ValueError("Provide distinct vocabulary terms")
    for term in terms:
        if (not 3 <= len(term) <= 64 or not re.fullmatch(r"[^\W\d_][^\W_]*(?: [^\W_]+)*", term)
                or not all(c.isalpha() for c in term[:3])):
            raise ValueError("Terms must begin with three letters and use letters, numbers or interior spaces")
    quoted = ",\n        ".join(json.dumps(t) for t in terms)
    return "final class ApprovedTerms {\n    static final String[] WORDS = {\n        " + quoted + "\n    };\n}\n"


def pinned_source(terms):
    quoted = ", ".join(json.dumps(t) for t in terms)
    return "final class PinnedTerms { static final String[] WORDS = {" + quoted + "}; }\n"


def compile_vocabulary(a, work, pinned=(), preserve_terms=False):
    classes = work / "classes"
    classes.mkdir()
    # When updating an installed vocabulary, only compile against its ABI. Keep the
    # original private class from the signed base in the final DEX.
    terms = "final class ApprovedTerms { static String[] WORDS; }" if preserve_terms else terms_source(a.vocabulary)
    (work / "ApprovedTerms.java").write_text(terms)
    (work / "PinnedTerms.java").write_text(pinned_source(pinned))
    shutil.copyfile(HERE / "CandidateAbi.java.stub", work / "CandidateAbi.java")
    compiler = ["java", "-jar", a.ecj] if a.ecj else ["javac"]
    run(*compiler, "-source", "8", "-target", "8", "-proc:none", "-classpath", a.android_jar,
        "-d", classes, HERE / "AsiVocabulary.java", work / "ApprovedTerms.java", work / "PinnedTerms.java", work / "CandidateAbi.java")
    jar = work / "vocabulary.jar"
    with zipfile.ZipFile(jar, "w") as archive:
        items = sorted(classes.glob("AsiVocabulary*.class")) + [classes / "PinnedTerms.class"]
        if not preserve_terms:
            items.append(classes / "ApprovedTerms.class")
        for item in items:
            archive.write(item, item.name)
    run(a.tools / "d8", "--min-api", "29", "--lib", a.android_jar, "--classpath", classes,
        "--output", work, jar)


def build(a):
    with a.base.open("rb") as f:
        if hashlib.file_digest(f, "sha256").hexdigest() != BASE_SHA:
            raise ValueError("Expected the original signed 0.25 APK")
    if a.out.exists() or not os.environ.get("ASI_KS_PASS"):
        raise ValueError("Choose a new output and supply the existing signing credentials")
    with tempfile.TemporaryDirectory() as tmp, zipfile.ZipFile(a.base) as base:
        work = Path(tmp)
        compile_vocabulary(a, work)
        manifest = once(base.read("AndroidManifest.xml"), struct.pack("<HBBI", 8, 0, 16, 176071794),
                        struct.pack("<HBBI", 8, 0, 16, 176071795))
        manifest = once(manifest, "18.6.3-asi0.25".encode("utf-16le"), "18.6.3-asi0.26".encode("utf-16le"))
        with zipfile.ZipFile(work / "input.zip", "w") as archive:
            archive.writestr("classes.dex", base.read("classes2.dex"))
        apktool = ["java", "-Xmx1500m", "-jar", a.apktool]
        run(*apktool, "d", "-r", "-j", "3", "-o", work / "decoded", work / "input.zip")
        patch(work / "decoded/smali")
        modified = work / "keyboard.zip"
        run(*apktool, "b", "-j", "3", "-o", modified, work / "decoded")
        package_update(a, work, base, modified, manifest, {"classes2.dex": "classes.dex"}, "classes12.dex")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for flag in ("base", "tools", "android-jar", "apktool", "keystore", "out", "vocabulary"):
        parser.add_argument("--" + flag, required=True, type=Path)
    parser.add_argument("--ecj", type=Path)
    build(parser.parse_args())
