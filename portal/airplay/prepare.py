"""Generate Shairport's binary /info template and patch the clock helper per ABI."""
import hashlib
from pathlib import Path
import plistlib
import shutil
import subprocess
import sys
import tempfile

src = Path(sys.argv[1])
out = src / "ap2" / sys.argv[2]
scripts = Path(__file__).parent
plists = out / "plists"
plists.mkdir(exist_ok=True)
data = plistlib.loads((src / "sync/plists/get_info_response.xml").read_bytes())
blob = plistlib.dumps(data, fmt=plistlib.FMT_BINARY, sort_keys=False)
(plists / "get_info_response.h").write_text(
    "#include <stddef.h>\nextern unsigned char get_info_response_plist[];\n"
    "extern size_t get_info_response_plist_len;\n"
)
(plists / "get_info_response.c").write_text(
    '#include "get_info_response.h"\nunsigned char get_info_response_plist[] = {'
    + ",".join(map(str, blob))
    + "};\nsize_t get_info_response_plist_len = sizeof(get_info_response_plist);\n"
)

archive = src / "ap2/nqptp.tar.gz"
patches = sorted((src / "android/native/patches/nqptp").glob("000[23]*")) + [scripts / "nqptp.patch"]
key = hashlib.sha256(b"".join(p.read_bytes() for p in [archive, *patches])).hexdigest()
dest = out / "nqptp"
if not (dest / ".patches").exists() or (dest / ".patches").read_text() != key:
    with tempfile.TemporaryDirectory(dir=out) as tmp:
        subprocess.run(["tar", "-xf", archive, "-C", tmp, "--strip-components=1"], check=True)
        for patch in patches:
            subprocess.run(["patch", "-f", "-p1"], input=patch.read_bytes(), cwd=tmp, check=True)
        (Path(tmp) / "config.h").touch()
        (Path(tmp) / ".patches").write_text(key)
        if dest.exists():
            shutil.rmtree(dest)
        shutil.copytree(tmp, dest)
