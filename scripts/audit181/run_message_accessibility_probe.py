#!/usr/bin/env python3
"""Compile and run an isolated accessibility APK using cached Android SDK libraries."""
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import zipfile

root = Path(__file__).resolve().parents[2]
home = Path.home()
sdk = Path(os.environ.get('ANDROID_HOME') or home / 'Library/Android/sdk')
bt = sdk / 'build-tools/37.0.0'
platform = sdk / 'platforms/android-37.0/android.jar'
cache = home / '.gradle/caches/modules-2/files-2.1'
main = 'org.thunderdog.challegram.component.chat'
package = 'dev.vibegram.audit181.a11yprobe'
serial = sys.argv[1]
adb = [str(sdk/'platform-tools/adb'), '-s', serial]


def run(*args, capture=False):
    r = subprocess.run(list(map(str,args)), check=True, text=True, capture_output=capture)
    return r.stdout or ''


def installed():
    r = subprocess.run([*adb, 'shell', 'pm', 'path', package], text=True, capture_output=True)
    if r.returncode not in (0, 1) or (r.returncode == 1 and (r.stdout.strip() or r.stderr.strip())):
        r.check_returncode()
    return r.stdout.startswith('package:')


with tempfile.TemporaryDirectory(prefix='vg-a11y-probe-') as d:
    d = Path(d)
    assert run(*adb,'emu','avd','name',capture=True).splitlines()[0] == 'Pixel_10_Pro_Fold'
    assert not installed(), 'existing package; refusing to replace'
    jars = []
    core_ids = []
    for artifact, ver in [('androidx.customview/customview','1.0.0'), ('androidx.core/core','1.19.1')]:
        arr = list((cache/artifact/ver).glob('*/*.aar'))
        assert len(arr) == 1, (artifact, arr)
        jar = d/(arr[0].stem+'.jar')
        with zipfile.ZipFile(arr[0]) as z:
            jar.write_bytes(z.read('classes.jar'))
            if artifact == 'androidx.core/core':
                core_ids = [line.split()[2] for line in z.read('R.txt').decode().splitlines() if line.startswith('int id ')]
        jars.append(jar)
    jars.extend((cache/'androidx.collection/collection/1.1.0').glob('*/*.jar'))
    jars.extend((cache/'androidx.annotation/annotation/1.3.0').glob('*/*.jar'))
    manifest=d/'AndroidManifest.xml'
    manifest.write_text(f'''<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{package}">
      <uses-sdk android:minSdkVersion="33" android:targetSdkVersion="35" />
      <application android:label="Vibegram accessibility probe">
        <activity android:name="{main}.MessageAccessibilityProbe$FixtureActivity" android:exported="false" />
      </application>
      <instrumentation android:name="{main}.MessageAccessibilityProbe" android:targetPackage="{package}" />
    </manifest>''')
    # ViewCompat references library resource IDs for tags even in a minimal isolated app.
    # Generate real APK resources and an androidx.core.R namespace from the AAR symbols.
    resources=d/'res'/'values'; resources.mkdir(parents=True)
    assert core_ids
    (resources/'ids.xml').write_text('<resources>'+''.join(f'<item type="id" name="{name}"/>' for name in core_ids)+'</resources>')
    compiled=d/'res.zip'; generated=d/'generated'; generated.mkdir()
    run(bt/'aapt2','compile','--dir',d/'res','-o',compiled)
    unsigned=d/'unsigned.apk'; apk=d/'probe.apk'
    run(bt/'aapt2','link','-o',unsigned,'-I',platform,'--manifest',manifest,'--java',generated,'--extra-packages','androidx.core',compiled)
    classes=d/'classes'; classes.mkdir()
    run('javac','--release','11','-cp',os.pathsep.join(map(str,[platform,*jars])),'-d',classes,
        generated/'androidx/core/R.java',
        Path(__file__).with_name('MessageAccessibilityProbe.java'),
        root/'app/src/main/java/org/thunderdog/challegram/component/chat/MessageContentAccessibility.java')
    run('jar','cf',d/'probe.jar','-C',classes,'.')
    run(bt/'d8','--lib',platform,'--min-api','33','--output',d,d/'probe.jar',*jars)

    with zipfile.ZipFile(unsigned,'a') as z:
        for dex in d.glob('classes*.dex'):
            z.write(dex,dex.name)
    run(bt/'apksigner','sign','--ks',home/'.android/debug.keystore','--ks-key-alias','androiddebugkey','--ks-pass','pass:android','--key-pass','pass:android','--out',apk,unsigned)
    try:
        result=run(*adb,'install',apk,capture=True)
        assert 'Success' in result,result
        result=run(*adb,'shell','am','instrument','-w','-r',f'{package}/{main}.MessageAccessibilityProbe',capture=True)
        print(result)
        assert all(marker in result for marker in ('PASS Android provider:', 'PASS Android accessibility window:', 'INSTRUMENTATION_CODE: -1')), 'accessibility instrumentation failed'
    finally:
        if installed():
            print(run(*adb,'uninstall',package,capture=True).strip())
        assert not installed()
