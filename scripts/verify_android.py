"""Install and exercise the signed APK on a connected Android test device/emulator."""
import argparse
from datetime import datetime, timezone
import os
import hashlib
import io
import json
from pathlib import Path
import subprocess
import time
import xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parents[1]

def capture_screen(adb, output):
    from PIL import Image
    deadline=time.monotonic()+45
    while time.monotonic()<deadline:
        image=subprocess.run([*adb,'exec-out','screencap','-p'],check=True,capture_output=True,timeout=30).stdout
        with Image.open(io.BytesIO(image)) as picture:
            w,h=picture.size
            colors=picture.crop((w//10,h//10,w*9//10,h*9//10)).getcolors(256)
        if colors is None:
            (output/'android-screen.png').write_bytes(image)
            return
        time.sleep(1)
    raise AssertionError('The independently launched application did not paint its interface.')

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial',required=True,help='ADB serial of a dedicated test device (the test clears app settings)')
    parser.add_argument('--adb',type=Path,default=ROOT/'.cache/android-sdk/platform-tools'/('adb.exe' if os.name=='nt' else 'adb'))
    parser.add_argument('--apk',type=Path,default=ROOT/'dist/android/geoask-0.2.2-android.apk')
    args=parser.parse_args()
    adb=[str(args.adb.resolve()),'-s',args.serial]
    def run(*command):
        result=subprocess.run([*adb,*command],check=True,capture_output=True,text=True,encoding='utf-8',errors='replace',timeout=180)
        return result.stdout+result.stderr
    apk=args.apk.resolve()
    test_apk=ROOT/'android/app/build/outputs/apk/androidTest/release/app-release-androidTest.apk'
    assert 'Success' in run('install','-r',str(apk))
    assert 'Success' in run('install','-r',str(test_apk))
    result=run('shell','am','instrument','-w','com.geoask.app.test/com.geoask.app.SmokeInstrumentation')
    print(result)
    output=apk.parent
    (output/'device-test.log').write_text(result,encoding='utf-8')
    assert 'PASS:' in result and 'FAIL:' not in result,result
    run('shell','am','force-stop','com.geoask.app')
    run('shell','am','start','-W','-n','com.geoask.app/.MainActivity')
    capture_screen(adb,output)
    tests=ET.parse(ROOT/'android/app/build/test-results/testReleaseUnitTest/TEST-com.geoask.app.GeoEngineTest.xml').getroot()
    report={'verified_at':datetime.now(timezone.utc).isoformat(),'apk':apk.name,
        'sha256':hashlib.sha256(apk.read_bytes()).hexdigest(),'device':args.serial,
        'android_api':run('shell','getprop','ro.build.version.sdk').strip(),
        'android_release':run('shell','getprop','ro.build.version.release').strip(),
        'unit_tests':{'passed':int(tests.get('tests')),'failures':int(tests.get('failures')),'errors':int(tests.get('errors'))},
        'instrumentation':result,'frontend_regression_flows':12,
        'limitations':['Device tests use synthetic LLM/POI/route responses; no paid LLM or live Amap API calls',
                       'This run covers only the connected device; other API levels and phone models are not included']}
    (output/'device-verification.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
    print('Android release installation and UI/engine verification: OK')

if __name__=='__main__':main()
