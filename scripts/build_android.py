"""Build and verify a signed standalone Android APK (JDK 17+, Android SDK 35)."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[1]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--sdk', type=Path, default=Path(os.environ.get('ANDROID_HOME', ROOT / '.cache/android-sdk')))
    parser.add_argument('--output-dir', type=Path, default=ROOT / 'dist/android')
    parser.add_argument('--with-tests', action='store_true', help='Run JVM tests/lint and build the separate device test APK')
    args = parser.parse_args()
    sdk = args.sdk.resolve()
    tools = sdk / 'build-tools/35.0.0'
    if not (sdk / 'platforms/android-35/android.jar').is_file():
        raise SystemExit('Install platforms;android-35 and build-tools;35.0.0 using Android SDK Manager first.')
    env = os.environ.copy()
    env['ANDROID_HOME'] = str(sdk)
    (ROOT / 'android/local.properties').write_text('sdk.dir=' + sdk.as_posix().replace(':', '\\:') + '\n', encoding='utf-8', newline='\n')
    # Keep this key for future APK updates. It and its password are never packaged or tracked.
    signing = ROOT / '.cache/android-signing'
    signing.mkdir(parents=True, exist_ok=True)
    profile = signing / 'signing.json'
    if 'GEOASK_ANDROID_KEYSTORE' not in env:
        if profile.exists():
            credentials = json.loads(profile.read_text(encoding='utf-8'))
        else:
            credentials = {'password': secrets.token_urlsafe(36)}
            profile.write_text(json.dumps(credentials), encoding='utf-8')
        env['GEOASK_ANDROID_KEYSTORE'] = str(signing / 'geoask-release.jks')
        env['GEOASK_ANDROID_STORE_PASSWORD'] = credentials['password']
        env['GEOASK_ANDROID_KEY_PASSWORD'] = credentials['password']
    for field in ('GEOASK_ANDROID_STORE_PASSWORD', 'GEOASK_ANDROID_KEY_PASSWORD'):
        if not env.get(field):
            raise SystemExit(f'Missing {field} for the selected release key.')
    keytool = str(Path(env['JAVA_HOME']) / 'bin/keytool.exe') if os.name == 'nt' and env.get('JAVA_HOME') else 'keytool'
    if not Path(env['GEOASK_ANDROID_KEYSTORE']).exists():
        subprocess.run([keytool, '-genkeypair', '-keystore', env['GEOASK_ANDROID_KEYSTORE'],
            '-storepass:env', 'GEOASK_ANDROID_STORE_PASSWORD', '-keypass:env', 'GEOASK_ANDROID_KEY_PASSWORD',
            '-alias', 'geoask', '-keyalg', 'RSA', '-keysize', '3072', '-validity', '10000',
            '-dname', 'CN=geoask, O=geoask', '-storetype', 'JKS'], env=env, check=True)
    wrapper = ROOT / 'android' / ('gradlew.bat' if os.name == 'nt' else 'gradlew')
    if os.name != 'nt':
        wrapper.chmod(wrapper.stat().st_mode | 0o111)
    tasks = ['assembleRelease']
    if args.with_tests:
        tasks += ['testReleaseUnitTest', 'lintRelease', 'assembleReleaseAndroidTest']
    subprocess.run([str(wrapper), *tasks, '--console=plain'], cwd=ROOT / 'android', env=env, check=True)
    original = ROOT / 'android/app/build/outputs/apk/release/app-release.apk'
    output = args.output_dir.resolve()
    output.mkdir(parents=True, exist_ok=True)
    metadata = json.loads((original.parent / 'output-metadata.json').read_text(encoding='utf-8'))
    version = metadata['elements'][0]['versionName']
    target = output / f'geoask-{version}-android.apk'
    shutil.copyfile(original, target)
    verifier = tools / ('apksigner.bat' if os.name == 'nt' else 'apksigner')
    signature = subprocess.run([str(verifier), 'verify', '--verbose', '--print-certs', str(target)],
                               env=env, check=True, capture_output=True, text=True)
    # Check every shared UI resource and the upstream Lens license in the actual APK.
    with zipfile.ZipFile(target) as package:
        for source in sorted((ROOT / 'web').rglob('*')):
            if source.is_file() and source.name != 'index.html':
                member = 'assets/web/' + source.relative_to(ROOT / 'web').as_posix()
                assert package.read(member) == source.read_bytes(), member
        html = package.read('assets/web/index.html')
        assert b'/android.js' in html and b'__GEOASK_TOKEN__' not in html
        for name in ('assets/web/android.js', 'assets/web/android.css', 'assets/plan-prompt.txt'):
            assert package.read(name), name
        assert package.read('assets/LICENSE')
        for name in package.namelist():
            if name.endswith('.dex'):
                assert b'android-test-llm' not in package.read(name), 'Device test fixtures included in release'
        assert not any(Path(n).suffix in {'.jks', '.keystore'} or Path(n).name in {'signing.json', 'connection.dat', '.env'}
                       for n in package.namelist())
    digest = hashlib.sha256(target.read_bytes()).hexdigest()
    (output / 'SHA256SUMS.txt').write_text(f'{digest}  {target.name}\n', encoding='utf-8')
    report = {'version': version, 'file': target.name, 'bytes': target.stat().st_size, 'sha256': digest,
              'signature': signature.stdout.splitlines(), 'shared_assets_match': True,
              'min_android_api': 26, 'target_android_api': 35, 'native_backend': 'Java HTTPS + Android WebView',
              'requires_desktop_server': False}
    (output / 'build-verification.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
    print(f'Android APK: {target}\nSHA256: {digest}')


if __name__ == '__main__':
    main()
