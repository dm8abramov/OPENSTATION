"""Rebase upstream's absolute data paths into the child process's private cwd.

Only stage native sources, never rewrite the checkout or vendor dependencies.
ProcessBuilder supplies the application-specific directory before exec.
"""
from pathlib import Path
import shutil

root = Path(__file__).resolve().parents[1]
src = root / 'daemon'
dest = root / 'build/portal/native'
dest.mkdir(exist_ok=True, parents=True)
for path in src.iterdir():
    if path.name in ('src', 'web_ui', 'build', 'CMakeLists.txt'):
        continue
    link = dest / path.name
    if not link.exists():
        link.symlink_to(path)
shutil.copyfile(src / 'CMakeLists.txt', dest / 'CMakeLists.txt')
for path in (src / 'src').rglob('*'):
    if not path.is_file():
        continue
    target = dest / path.relative_to(src)
    target.parent.mkdir(exist_ok=True, parents=True)
    data = path.read_bytes()
    if path.suffix in ('.hpp', '.h', '.cpp', '.cc'):
        data = data.replace(b'/data/local/openstation', b'.')
        data = data.replace(b'Yandex Station Max (yandexstation_2 / S905X2)', b'SberPortal (stargate)')
        data = data.replace(b'OpenStation Max', b'OpenStation SberPortal')
        data = data.replace(b'com.openstation.launcher/.', b'com.openstation.launcher.sberportal/com.openstation.launcher.')
    if not target.exists() or target.read_bytes() != data:
        target.write_bytes(data)

# Stage the Portal UI separately, keeping all upstream assets untouched.
web = dest / 'web_ui'
if web.is_symlink():
    web.unlink()
shutil.copytree(src / 'web_ui', web, dirs_exist_ok=True)
for path, marker, replacement in [
    ('index.html', '<title>OpenStation Max', '<title>OpenStation СберПортал'),
    ('index.html', '<h2>Состояние станции</h2>', '<h2>Состояние СберПортала</h2>'),
    ('index.html', 'Определяем ревизию платы…', 'Проверяем СберПортал…'),
    ('index.html', 'download="OpenStation-Max.log"', 'download="OpenStation-SberPortal.log"'),
    ('index.html', '<script src="/app.js"></script>',
     '<script src="/portal.js"></script>\n  <script src="/app.js"></script>'),
    ('index.html', '<strong>AirPlay 2</strong>', '<strong>AirPlay · звук</strong>'),
    ('app.js', 'В AirPlay на устройстве в той же сети выберите «Яндекс станция Макс».',
     'На iPhone или Mac в той же сети выберите «SberPortal». Подключение без пароля.'),
    ('app.js', 'if (installing) mediaReceiverTimer =',
     'if (installing || data.airplay?.state === "starting") mediaReceiverTimer ='),
    ('app.js', 'function openWizard(step = 1) {',
     'function openWizard(step = 1) { return; // Native setup on SberPortal.'),
]:
    page = web / path
    body = page.read_text()
    if body.count(marker) != 1:
        raise ValueError(f'Check upstream Portal integration in {page}')
    page.write_text(body.replace(marker, replacement))
shutil.copyfile(root / 'portal/web.js', web / 'portal.js')
