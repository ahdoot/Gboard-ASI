"""Build 0.32 from signed 0.31, reusing the existing soft backspace repeat."""
import argparse
import hashlib
from pathlib import Path
import struct
import tempfile
import zipfile

from build_word_backspace import replace_once
from update_apk import compile_bridge, package_update, run

BASE_SHA = "b841aa7043bf541c33d781d4c48239784f62ef7491d7ee6be027f3d571cae1b8"
HELPER = "Llocal/gboard/asi/NumericBackspace;"


def patch_service(text):
    signature = ".method public final aw(Loas;)Z\n"
    start = text.index(signature)
    end = text.index(".end method", start)
    # Both basic and spatial touch handlers attach the SoftKeyDef. Hardware
    # Ctrl+Backspace has a KeyEvent, and ordinary taps have key code 67.
    anchor = "    const/16 v1, -0x273a"
    hook = f"""    const/16 v1, -0x2795
    if-ne v0, v1, :asi_other_key
    move-object/from16 v1, p1
    iget-object v2, v1, Loas;->c:Lcom/google/android/libraries/inputmethod/metadata/SoftKeyDef;
    if-eqz v2, :asi_other_key
    iget-object v2, v1, Loas;->u:Landroid/view/KeyEvent;
    if-nez v2, :asi_other_key
    const/4 v2, 0x0
    invoke-virtual/range {{p0 .. p0}}, Lpbb;->ah()Louu;
    move-result-object v3
    if-eqz v3, :asi_check_field
    invoke-virtual {{v3}}, Louu;->i()Lpvl;
    move-result-object v3
    sget-object v4, Lpvl;->c:Lpvl;
    if-ne v3, v4, :asi_check_field
    const/4 v2, 0x1
    :asi_check_field
    move-object/from16 v3, p0
    invoke-static {{v3, v2}}, {HELPER}->repeat(Landroid/inputmethodservice/InputMethodService;Z)Z
    move-result v2
    if-eqz v2, :asi_other_key
    return v2
    :asi_other_key
"""
    return text[:start] + replace_once(text[start:end], anchor, hook + anchor) + text[end:]


def build(args):
    with args.base.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != BASE_SHA:
            raise ValueError("Expected signed Gboard ASI 0.31")
    if args.out.exists():
        raise ValueError("Choose a fresh output path")
    with tempfile.TemporaryDirectory() as temp, zipfile.ZipFile(args.base) as apk:
        work = Path(temp)
        compile_bridge(args, work, Path(__file__).with_name("NumericBackspace.java"))
        input_dex, output_dex, decoded = work / "service.zip", work / "updated.zip", work / "decoded"
        with zipfile.ZipFile(input_dex, "w") as mini:
            mini.writestr("classes.dex", apk.read("classes2.dex"))
        apktool = ["java", "-Xmx1500m", "-jar", args.apktool]
        run(*apktool, "d", "-r", "-j", "3", "-o", decoded, input_dex)
        service = decoded / "smali/pbb.smali"
        service.write_text(patch_service(service.read_text()))
        run(*apktool, "b", "-j", "3", "-o", output_dex, decoded)
        manifest = replace_once(apk.read("AndroidManifest.xml"), struct.pack("<HBBI", 8, 0, 16, 176071800),
                                struct.pack("<HBBI", 8, 0, 16, 176071801))
        manifest = replace_once(manifest, "18.6.3-asi0.31".encode("utf-16le"), "18.6.3-asi0.32".encode("utf-16le"))
        last = max(int(name[7:-4]) for name in apk.namelist() if name.startswith("classes") and name[7:-4].isdigit() and name.endswith(".dex"))
        package_update(args, work, apk, output_dex, manifest, {"classes2.dex": "classes.dex"}, f"classes{last + 1}.dex")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for flag in ("base", "out", "tools", "apktool", "keystore", "android-jar"):
        parser.add_argument("--" + flag, type=Path, required=True)
    parser.add_argument("--ecj", type=Path)
    build(parser.parse_args())
