"""The Android package stays on the same plan prompt and web hooks as desktop."""
from pathlib import Path
import subprocess

import geoask as g

ROOT = Path(__file__).resolve().parents[1]


def test_android_plan_prompt_matches_desktop():
    text = (ROOT / 'android/app/src/main/prompt/plan-prompt.txt').read_text(encoding='utf-8')
    assert text.strip() == g.PLAN_PROMPT.strip()


def test_android_frontend_hooks_stay_off_the_desktop_path():
    app = (ROOT / 'web/app.js').read_text(encoding='utf-8')
    assert "config.platform==='android'" in app
    assert "export-csv" in app
    assert "/api/export?result_id=" in app
    assert '无法连接本地服务，请重新启动 geoask。' in app
    assert '应用暂时无法完成操作，请重试。' in app
    assert '应用已退出。' in app
    mobile = (ROOT / 'android/app/src/main/mobile/android.js').read_text(encoding='utf-8')
    assert 'GeoaskNative' in mobile
    assert '长按地图设置起点' in mobile
    assert '使用当前位置' in mobile
    assert '__geoaskExport' in mobile
    activity = (ROOT / 'android/app/src/main/java/com/geoask/app/MainActivity.java').read_text(encoding='utf-8')
    assert 'moveTaskToBack(true)' in activity
    assert 'webrd0[1-4]' in activity
    assert 'https://webrd04.is.autonavi.com' in activity
    page = (ROOT / 'web/index.html').read_text(encoding='utf-8')
    assert 'viewport-fit=cover' in page
    assert 'pinch' in (ROOT / 'web/map.js').read_text(encoding='utf-8')


def test_android_release_metadata_excludes_secrets():
    manifest = (ROOT / 'android/app/src/main/AndroidManifest.xml').read_text(encoding='utf-8')
    gradle = (ROOT / 'android/app/build.gradle').read_text(encoding='utf-8')
    assert 'android:usesCleartextTraffic="false"' in manifest
    assert 'android:allowBackup="false"' in manifest
    assert 'ACCESS_FINE_LOCATION' in manifest and 'ACCESS_COARSE_LOCATION' in manifest
    assert 'minSdk 26' in gradle and 'targetSdk 35' in gradle and 'compileSdk 35' in gradle
    ignored = subprocess.check_output(
        ['git', 'check-ignore', '-v', 'android/local.properties', 'android/app/release.jks', '.cache/android-signing/geoask-release.jks'],
        cwd=ROOT, text=True)
    assert 'android/local.properties' in ignored
    assert 'geoask-release.jks' in ignored
