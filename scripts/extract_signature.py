#!/usr/bin/env python3
"""从 Google 地图安装包里提取「时间轴入口开关」的签名，供 Timeline Unlocker 模块使用。

地图更新后类名/字段名会变（混淆），本脚本按**不随混淆改变的 protobuf 字段号 136**
自动定位配置类、布尔字段名和读取它的 getter，输出可直接粘进模块设置页的签名。

用法:
    python3 extract_signature.py <地图的 base.apk 或 .apkm>

原理（详见仓库 README 的「强制时间轴入口」一节）:
  - 地图是否显示「您的时间轴」由一个 ClientParameters 布尔开关决定，proto 字段号 136。
  - 该字段所在的 protobuf 消息类，其 schema（RawMessageInfo）里 136 号字段类型为 BOOL，
    且相邻的 130/131/138/139 号字段也都是 BOOL —— 这组指纹在多个地图版本上唯一命中配置类。
  - Java 字段名 = objects[hasbits + 该字段在 schema 中的序号]（从类的 dynamicMethod 里取）。
  - getter = 返回该配置类、无参的方法。
依赖: Android SDK build-tools 里的 dexdump、aapt2（脚本会自动在 ANDROID_HOME 下找）。
"""
import os, re, sys, glob, struct, zipfile, tempfile, subprocess, shutil

PROTO = 136
NEIGHBORS = (130, 131, 138, 139)
BOOL_TYPE = 7


# ---------- dex 字符串池 & protobuf schema ----------

def _uleb(d, o):
    r = 0; s = 0
    while True:
        b = d[o]; o += 1
        r |= (b & 0x7f) << s
        if not (b & 0x80): break
        s += 7
    return r, o


def _mutf8(b):
    out = []; i = 0; n = len(b)
    while i < n:
        c = b[i]
        if c == 0: break
        if c < 0x80: out.append(c); i += 1
        elif (c & 0xE0) == 0xC0: out.append(((c & 0x1F) << 6) | (b[i + 1] & 0x3F)); i += 2
        elif (c & 0xF0) == 0xE0: out.append(((c & 0x0F) << 12) | ((b[i + 1] & 0x3F) << 6) | (b[i + 2] & 0x3F)); i += 3
        else: out.append(c); i += 1
    return out


def dex_strings(path):
    with open(path, 'rb') as f:
        d = f.read()
    size = struct.unpack_from('<I', d, 0x38)[0]
    off = struct.unpack_from('<I', d, 0x3c)[0]
    for i in range(size):
        so = struct.unpack_from('<I', d, off + i * 4)[0]
        _, p = _uleb(d, so); e = p
        while d[e] != 0: e += 1
        yield i, _mutf8(d[p:e])


class _Reader:
    def __init__(self, u): self.u = u; self.i = 0
    def nxt(self):
        v = self.u[self.i]; self.i += 1
        if v < 0xD800: return v
        r = v & 0x1FFF; sh = 13; v = self.u[self.i]; self.i += 1
        while v >= 0xD800:
            r |= (v & 0x1FFF) << sh; sh += 13; v = self.u[self.i]; self.i += 1
        return r | (v << sh)


def parse_schema(u):
    """解析 protobuf Lite RawMessageInfo 串，返回 (hasbits, {字段号: (类型, 序号)}) 或 None。"""
    try:
        r = _Reader(u)
        hdr = [r.nxt() for _ in range(10)]
        _flags, fc, _oneof, hasbits, mn, mx = hdr[0], hdr[1], hdr[2], hdr[3], hdr[4], hdr[5]
        if fc == 0 or fc > 4000 or mx < mn or mx > 100000:
            return None
        fields = {}
        for N in range(fc):
            num = r.nxt(); tb = r.nxt(); r.nxt()  # (号, 类型位, extra)
            fields[num] = (tb & 0xFF, N)
        if r.i != len(u):              # 消费量必须正好 = 严格校验
            return None
        if min(fields) != mn or max(fields) != mx:
            return None
        return hasbits, fields
    except Exception:
        return None


def find_config(dex_files):
    """返回 (dex路径, stringId, hasbits, 序号N, objIndex) 或 None。"""
    best = None
    for dx in dex_files:
        for sid, u in dex_strings(dx):
            if len(u) < 13:
                continue
            pr = parse_schema(u)
            if not pr:
                continue
            hasbits, fields = pr
            if fields.get(PROTO, (None,))[0] != BOOL_TYPE:
                continue
            nb = sum(1 for n in NEIGHBORS if fields.get(n, (None,))[0] == BOOL_TYPE)
            N = fields[PROTO][1]
            score = (nb, 1 if N == 25 else 0, hasbits)
            cand = (score, dx, sid, hasbits, N)
            if best is None or cand[0] > best[0]:
                best = cand
    if not best:
        return None
    _, dx, sid, hasbits, N = best
    return dx, sid, hasbits, N, hasbits + N


# ---------- dexdump 取类名/字段名/getter ----------

def find_tool(name):
    for base in (os.environ.get('ANDROID_HOME'), os.environ.get('ANDROID_SDK_ROOT'),
                 os.path.expanduser('~/Library/Android/sdk'),
                 os.path.expanduser('~/Android/Sdk')):
        if not base:
            continue
        hits = sorted(glob.glob(os.path.join(base, 'build-tools', '*', name)))
        if hits:
            return hits[-1]
    found = shutil.which(name)
    if found:
        return found
    sys.exit(f"找不到 {name}，请安装 Android SDK build-tools 或把它加入 PATH")


def config_class_and_field(dexdump, dex_path, string_id, obj_index):
    """流式 dexdump 该 dex，定位引用该 info 串的类，取 objects[obj_index] 字段名。"""
    lo, hi = string_id & 0xFF, (string_id >> 8) & 0xFF
    byte_re = re.compile(rf"1a[0-9a-f]{{2}} {lo:02x}{hi:02x}\b")  # const-string 指令字节
    proc = subprocess.Popen([dexdump, '-d', dex_path], stdout=subprocess.PIPE)
    cur_class = None
    owner = None
    # 第一遍找拥有该 info 串的类
    lines = []
    for raw in proc.stdout:
        l = raw.decode('latin-1', 'replace')
        lines.append(l)
        m = re.search(r"Class descriptor  : 'L([^;]+);'", l)
        if m:
            cur_class = m.group(1)
        elif 'const-string' in l and byte_re.search(l):
            owner = cur_class
    proc.wait()
    if not owner:
        return None, None
    # 第二遍（内存里）取 owner 类的 objects[obj_index]
    start = end = None
    for i, l in enumerate(lines):
        if re.search(rf"Class descriptor  : 'L{re.escape(owner)};'", l):
            start = i
        elif start is not None and "Class descriptor  : 'L" in l and i > start:
            end = i; break
    name = cur_idx = None
    field = None
    for l in lines[start:end]:
        m = re.search(r'const-string v\d+, "(.*?)" // string@', l)
        if m:
            name = m.group(1); continue
        m = re.search(r'const(?:/4|/16)? v\d+, #int (\d+)', l)
        if m:
            cur_idx = int(m.group(1)); continue
        if 'aput-object' in l and name is not None and cur_idx is not None:
            if cur_idx == obj_index:
                field = name
    return owner, field


def find_getters(dexdump, dex_files, config_class):
    pat = re.compile(rf"\]\s+([A-Za-z0-9_$]+)\.([A-Za-z0-9_$]+):\(\)L{re.escape(config_class)};")
    getters = set()
    for dx in dex_files:
        proc = subprocess.Popen([dexdump, '-d', dx], stdout=subprocess.PIPE)
        for raw in proc.stdout:
            l = raw.decode('latin-1', 'replace')
            if ':()L' in l:
                m = pat.search(l)
                if m and m.group(1) != config_class:   # 跳过配置类自身的方法
                    getters.add(f"{m.group(1)}.{m.group(2)}")
        proc.wait()
    return sorted(getters)


# ---------- 主流程 ----------

def extract_base_apk(path, workdir):
    if path.endswith('.apk'):
        return path
    # .apkm / .zip：取出 base.apk
    with zipfile.ZipFile(path) as z:
        names = z.namelist()
        if 'base.apk' not in names:
            sys.exit(f"{path} 里没有 base.apk（不是标准 apkm？）")
        z.extract('base.apk', workdir)
    return os.path.join(workdir, 'base.apk')


def maps_version(aapt2, apk):
    try:
        out = subprocess.check_output([aapt2, 'dump', 'badging', apk], stderr=subprocess.DEVNULL)
        m = re.search(r"versionName='([^']+)'", out.decode('utf-8', 'replace'))
        return m.group(1) if m else '?'
    except Exception:
        return '?'


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    src = sys.argv[1]
    if not os.path.isfile(src):
        sys.exit(f"文件不存在: {src}")
    dexdump = find_tool('dexdump')
    aapt2 = find_tool('aapt2')
    work = tempfile.mkdtemp(prefix='tlu-extract-')
    try:
        apk = extract_base_apk(src, work)
        ver = maps_version(aapt2, apk)
        print(f"地图版本: {ver}", file=sys.stderr)
        dexdir = os.path.join(work, 'dex')
        os.makedirs(dexdir, exist_ok=True)
        with zipfile.ZipFile(apk) as z:
            for n in z.namelist():
                if re.fullmatch(r'classes\d*\.dex', n):
                    z.extract(n, dexdir)
        dex_files = sorted(glob.glob(os.path.join(dexdir, '*.dex')))
        if not dex_files:
            sys.exit("apk 里没有 dex")
        print(f"扫描 {len(dex_files)} 个 dex 定位配置类…", file=sys.stderr)
        cfg = find_config(dex_files)
        if not cfg:
            sys.exit("没找到配置类（proto#136 指纹不匹配）。地图结构可能变化较大，"
                     "请把这个版本的 base.apk 发给维护者。")
        dx, sid, hasbits, N, obj_index = cfg
        print(f"配置 schema 在 {os.path.basename(dx)} (hasbits={hasbits}, 136号字段序号={N})",
              file=sys.stderr)
        cls, field = config_class_and_field(dexdump, dx, sid, obj_index)
        if not cls or not field:
            sys.exit("定位到 schema 但没取到类名/字段名；请把 base.apk 发给维护者。")
        print(f"配置类={cls} 布尔字段={field}，搜索 getter…", file=sys.stderr)
        getters = find_getters(dexdump, dex_files, cls)
        if not getters:
            sys.exit(f"找到 {cls}.{field} 但没有返回它的无参 getter；请把 base.apk 发给维护者。")
        sig = f"{cls}|{field}|{','.join(getters)}"
        json_line = (f'[{{"maps":"{ver}","config":"{cls}","field":"{field}",'
                     f'"getters":[{",".join(chr(34)+g+chr(34) for g in getters)}]}}]')
        print("\n# 复制下面一行(紧凑格式)，粘贴到模块设置页的「时间轴入口签名」框：", file=sys.stderr)
        print(sig)
        print("\n# 或 JSON 格式(同样可粘贴)：", file=sys.stderr)
        print(json_line)
    finally:
        shutil.rmtree(work, ignore_errors=True)


if __name__ == '__main__':
    main()
