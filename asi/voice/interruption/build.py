"""Build the interruption-buffer update on top of the signed ASI 0.22 release."""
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
from update_apk import run, package_update
from manifest import add_service

BASE = '465efc1007727e12e6dbd05985bc0851fe9e68e244c912a7d5513d19ece89548'
PREFIX = 'Llocal/gboard/asi/'
V, P, T, F = [PREFIX + n + ';' for n in ('AsiVoice', 'DictatedText', 'MicTouch', 'FocusGrace')]
IME = 'Landroid/inputmethodservice/InputMethodService;'
EXT = 'Landroid/view/inputmethod/ExtractedText;'
STR = 'Ljava/lang/String;'
IC = 'Landroid/view/inputmethod/InputConnection;'


def once(s, old, new):
    if s.count(old) != 1:
        raise ValueError(f'Unexpected number of patch points for {old!r}')
    return s.replace(old, new)


def body(s, sig, edit):
    match = re.search(r'^\.method [^\n]*?' + re.escape(sig) + r'\n.*?^\.end method$', s, re.M | re.S)
    if not match:
        raise ValueError('Missing method ' + sig)
    return s[:match.start()] + edit(match.group()) + s[match.end():]


def after(s, sig, target, code):
    return body(s, sig, lambda m: once(m, target, target + '\n' + code))


def prologue(s, sig, code):
    def inject(m):
        return re.sub(r'(    \.locals \d+\n)', lambda x: x.group() + code + '\n', m, count=1)
    return body(s, sig, inject)


def call(registers, sig):
    return f'    invoke-static {{{registers}}}, {F}->{sig}'


def fields(s, names):
    for name in names:
        s, n = re.subn(r'^\.field private ((?:(?:static|final) )*'+name+r':)', r'.field \1', s, flags=re.M)
        assert n == 1, name
    return s


def voice(s):
    s = fields(s, ('visible', 'ime', 'chip', 'editor', 'phrase', 'touch', 'held', 'stopping'))
    for name, old, typ in [('graceEnd','end','V'), ('graceRefresh','refresh','V'), ('graceEditable','canDictate','Z')]:
        ret = 'return-void' if typ == 'V' else 'move-result p0\n    return p0'
        s += f'\n.method {name}(){typ}\n    .locals 0\n    invoke-direct {{p0}}, {V}->{old}(){typ}\n    {ret}\n.end method\n'
    s = prologue(s, 'hide('+IME+')V', call('p0','hidden('+IME+')Z') + '''
    move-result v0
    if-eqz v0, :normal_hide
    return-void
    :normal_hide''')
    sig = 'show('+IME+')V'
    s = body(s,sig,lambda m: once(m,V+'->hide',F+'->destroy'))
    s = after(s, sig, f'    invoke-direct {{v0}}, {V}->refresh()V', call('v0','shown('+V+')V'))
    s = after(s, sig, f'    sput-object v1, {V}->visible:{V}', call('v1','shown('+V+')V'))
    s = prologue(s,'selection('+IME+'IIIIII)Z', call('p0','skipSelection('+IME+')Z') + '''
    move-result v0
    if-eqz v0, :normal_selection
    const/4 v0, 0
    return v0
    :normal_selection''')
    s = after(s,'current(I)Z','    :cond_0', call('p0','buffering('+V+')Z') + f'''
    move-result v0
    if-eqz v0, :normal_current
    const/4 v0, 1
    return v0
    :normal_current
    iget-object p1, p0, {V}->editor:{IC}
    if-eqz p1, :cond_2''')
    def sample(m):
        pattern = r'(->getExtractedText\([^\n]+\n\s*move-result-object v1)'
        m, n = re.subn(pattern, r'\1\n    move-object v6, v1', m)
        assert n == 1
        point = f'    iput-object v1, p0, {V}->phrase:{P}'
        return once(m, point, point + '\n' + call('p0, v6','started('+V+EXT+')V'))
    s = body(s,'startFromTouch()V',sample)
    s = prologue(s,'end()V',call('p0','ending('+V+')V'))
    point = '    iget-object p0, p0, '+V+'->frame:Landroid/widget/FrameLayout;'
    s = body(s,'refresh()V',lambda m: once(m,point,call('p0','decorate('+V+')V')+'\n'+point))
    return prologue(s,'lambda$new$0$local-gboard-asi-AsiVoice(Landroid/view/View;)V',
                    call('p0','tapChip('+V+')Z')+'''
    move-result p1
    if-eqz p1, :normal_click
    return-void
    :normal_click''')


def phrase(s):
    s = once(s,'.class final ','.class ')
    s = fields(s, ('editor','preview'))
    s = once(s,'.field final editor:', '.field editor:')
    def patch(m):
        pattern = r'(->spaced\([^\n]+\n\s*move-result-object p1)'
        m, n = re.subn(pattern, lambda x:x.group()+'\n'+call('p0, p1','candidate('+P+STR+')V'),m)
        assert n == 1
        for method in ('commitText', 'setComposingText'):
            op = f'    invoke-interface {{p2, p1, v1}}, {IC}->{method}(Ljava/lang/CharSequence;I)Z'
            m = once(m,op,call('p0, p1','mark('+P+STR+')Ljava/lang/CharSequence;')+
                     '\n    move-result-object v3\n'+op.replace('p2, p1, v1','p2, v3, v1'))
        return m
    s = body(s,'replace('+STR+'Z)Z', patch)
    for name, complete in (('partial', 0),('finish',1)):
        sig = name+'('+STR+')Z'
        s = once(s,'.method '+sig, '.method private native'+sig)
        s += f'''
.method {sig}
    .locals 2
    invoke-direct {{p0, p1}}, {P}->native{sig}
    move-result v0
    if-eqz v0, :done
    const/4 v1, {complete}
{call('p0, p1, v1','written('+P+STR+'Z)V')}
    :done
    return v0
.end method
'''
    return s


def touch(s):
    s = fields(s,('press','voice'))
    s = prologue(s,'onTouchEvent(Landroid/view/MotionEvent;)Z',
                 call('p0, p1','touch('+T+'Landroid/view/MotionEvent;)Z')+'''
    move-result v0
    if-eqz v0, :normal_mic
    const/4 v0, 1
    return v0
    :normal_mic''')
    return body(s,'finishGesture(Z)V',lambda m: once(m,'    return-void',
                call('p0','armed('+V+')V')+'\n    return-void'))


def compile_java(a, work):
    abi, classes = work/'abi', work/'bridge'
    abi.mkdir()
    classes.mkdir()
    src = work/'VoiceAbi.java'
    shutil.copy(HERE/'VoiceAbi.java.stub', src)
    compiler = ['java','-jar',a.ecj] if a.ecj else ['javac']
    flags = ['-source','8','-target','8','-proc:none']
    run(*compiler,*flags,'-classpath',a.android_jar,'-d',abi,src, HERE.parents[1]/'haptics/DndHaptics.java')
    run(*compiler,*flags,'-classpath',f'{a.android_jar}:{abi}','-d',classes,*sorted(HERE.glob('*.java')))
    for folder in (abi, classes):
        with zipfile.ZipFile(folder.with_suffix('.jar'),'w') as z:
            for f in folder.rglob('*.class'):
                z.write(f,f.relative_to(folder))
    run(a.tools/'d8','--min-api','29','--lib',a.android_jar,'--classpath',abi.with_suffix('.jar'),
        '--output',work,classes.with_suffix('.jar'))


def build(a):
    with a.base.open('rb') as f:
        if hashlib.file_digest(f,'sha256').hexdigest() != BASE:
            raise ValueError('Expected signed 0.22')
    with tempfile.TemporaryDirectory() as temp, zipfile.ZipFile(a.base) as base:
        work = Path(temp)
        assert 'classes11.dex' not in base.namelist()
        compile_java(a,work)
        apktool = ['java','-Xmx1500m','-jar',a.apktool]
        combined = work/'patched.zip'
        with zipfile.ZipFile(combined,'w') as out:
            for idx in (2,6):
                mini, folder, result = work/f'{idx}.zip', work/f'dec{idx}',work/f'built{idx}.zip'
                name = f'classes{idx}.dex'
                with zipfile.ZipFile(mini,'w') as z:
                    z.writestr('classes.dex',base.read(name))
                run(*apktool,'d','-r','-j','4','-o',folder,mini)
                if idx == 2:
                    f = folder/'smali/pbb.smali'
                    f.write_text(body(f.read_text(),'onDestroy()V',
                                      lambda m: once(m,V+'->hide',F+'->destroy')))
                else:
                    for cls, fn in [('AsiVoice',voice),('DictatedText',phrase),('MicTouch',touch)]:
                        f = folder/'smali/local/gboard/asi'/f'{cls}.smali'
                        f.write_text(fn(f.read_text()))
                run(*apktool,'b','-j','4','-o',result,folder)
                with zipfile.ZipFile(result) as z:
                    out.writestr(name,z.read('classes.dex'))
        manifest = once(base.read('AndroidManifest.xml'),struct.pack('<HBBI',8,0,16,176071791),
                        struct.pack('<HBBI',8,0,16,176071793))
        manifest = once(manifest,'18.6.3-asi0.22'.encode('utf-16le'),'18.6.3-asi0.24'.encode('utf-16le'))
        package_update(a,work,base,combined,add_service(manifest),
                       {n:n for n in ('classes2.dex','classes6.dex')},'classes11.dex')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for k in ('base','out','android-jar','tools','apktool','keystore'):
        parser.add_argument('--'+k,type=Path,required=True)
    parser.add_argument('--ecj',type=Path)
    build(parser.parse_args())
