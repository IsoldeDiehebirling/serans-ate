"""aapt2 在 Windows 上把 assets 里的子目录写成了反斜杠（assets/web\\hero.html），
Android 的 AssetManager 按正斜杠找，于是全部 ERR_FILE_NOT_FOUND。
这里把 zip 条目名里的反斜杠统一换成正斜杠，其余内容原样保留。"""
import shutil
import sys
import zipfile

path = sys.argv[1]
tmp = path + ".tmp"

with zipfile.ZipFile(path) as src:
    entries = {}
    for info in src.infolist():
        name = info.filename.replace("\\", "/")
        if name in entries:
            raise SystemExit(f"duplicate normalized zip entry: {name}")
        entries[name] = info

    with zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED) as dst:
        for name, info in entries.items():
            ni = zipfile.ZipInfo(name, date_time=info.date_time)
            ni.compress_type = info.compress_type
            ni.external_attr = info.external_attr
            dst.writestr(ni, src.read(info))

shutil.move(tmp, path)
print("normalized zip entry names in", path)
