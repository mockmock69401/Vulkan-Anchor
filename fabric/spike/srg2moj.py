"""Copies a source tree with SRG member names turned into Mojang names, for the Fabric census compile.
Usage: srg2moj.py <namedToIntermediate.tsrg> <out dir> <src root>...
- identifiers and names inside descriptors/targets: the bare Mojang name;
- a string that is only an SRG method name (method = "m_1_"): the Mojang name, plus the descriptor when the class overloads it;
- remap = false is removed from every annotation whose arguments held an SRG name, so the Mixin processor checks it.
Prints what it changed."""
import os, re, sys, collections

tsrg, out, roots = sys.argv[1], sys.argv[2], sys.argv[3:]
info = {}                      # srg -> (class, named, desc or None)
names_in_class = collections.defaultdict(collections.Counter)
cls = None
for line in open(tsrg, encoding='utf-8'):
    if not line.strip():
        continue
    if not line.startswith('\t'):
        cls = line.split()[0]
        continue
    if line.startswith('\t\t'):
        continue
    p = line.split()
    if len(p) == 2:
        info[p[1]] = (cls, p[0], None)
    elif len(p) >= 3:
        info[p[2]] = (cls, p[0], p[1])
        names_in_class[cls][p[0]] += 1

tok = re.compile(r'\b([mf]_\d+_)\b')
ann = re.compile(r'@(\w+)\s*\(')
stats = collections.Counter()

def annotation_spans(s):
    spans = []
    for m in ann.finditer(s):
        i = m.end(); depth = 1; in_str = False
        while i < len(s) and depth:
            c = s[i]
            if in_str:
                if c == '\\': i += 1
                elif c == '"': in_str = False
            elif c == '"': in_str = True
            elif c == '(': depth += 1
            elif c == ')': depth -= 1
            i += 1
        spans.append((m.start(), i))
    return spans

def strip_remap(span_text):
    t = re.sub(r',\s*remap\s*=\s*false', '', span_text)
    t = re.sub(r'remap\s*=\s*false\s*,\s*', '', t)
    t = re.sub(r'\(\s*remap\s*=\s*false\s*\)', '', t)
    return t

def targets_vanilla(s):
    m = re.search(r'@Mixin\s*\(', s)
    if not m: return False
    a, b = next(sp for sp in annotation_spans(s) if sp[0] == m.start())
    arg = s[a:b]
    names = re.findall(r'"([\w.$/]+)"', arg)
    imports = dict((i.split('.')[-1], i) for i in re.findall(r'^import\s+([\w.]+);', s, re.M))
    for simple in re.findall(r'([\w.]+)\.class', arg):
        names.append(imports.get(simple.split('.')[0], simple) if '.' not in simple or simple.split('.')[0] in imports else simple)
    wild = re.findall(r'^import\s+([\w.]+)\.\*;', s, re.M)
    if any(w.startswith(('net.minecraft', 'com.mojang')) for w in wild):
        names += [n for n in names if '.' not in n] and ['net.minecraft.(wildcard)']
    return any(n.replace('/', '.').startswith(('net.minecraft', 'com.mojang')) for n in names)

MEMBER_ANN = ('@Shadow', '@Overwrite', '@Accessor', '@Invoker')

def decl_after(s, b):
    # the member declaration an annotation sits on: up to the first ; { or =, past any further annotations
    m = re.search(r'[;{=]', s[b:])
    return s[b:b + m.start()] if m else ''

def convert(s):
    # 0. a field of the mixin's own that the Mojang name of a shadow would collide with: renamed to vulkanmod$<name>
    names = {info[t][1] for t in tok.findall(s)}
    for n in sorted(names):
        own = False
        for ln in s.splitlines():
            t = ln.strip()
            if t.startswith(('@', '//', '*', 'return', 'import')) or '(' in t.split('=')[0]: continue
            head = t.split('=')[0].rstrip().rstrip(';').split()
            if len(head) >= 2 and head[-1] == n: own = True; break
        if own and not re.search(r'@Shadow[^;]*\b' + re.escape(n) + r'\s*;', s):
            parts = re.split(r'("(?:\\.|[^"\\])*")', s)
            s = ''.join(x if i % 2 else re.sub(r'(?<![\w$.])(this\.)?' + re.escape(n) + r'\b(?!\s*\()', lambda m, n=n: (m.group(1) or '') + 'vulkanmod$' + n, x) for i, x in enumerate(parts))
            stats['own field renamed (collision): ' + n] += 1
    # 1. remap = false out of annotations that hold an SRG name, or sit on a member whose declaration does
    spans = [sp for sp in annotation_spans(s)
             if tok.search(s[sp[0]:sp[1]]) or (s[sp[0]:sp[1]].startswith(MEMBER_ANN) and tok.search(decl_after(s, sp[1])))]
    # merge: keep only spans not contained in another
    outer = [sp for sp in spans if not any(o != sp and o[0] <= sp[0] and sp[1] <= o[1] for o in spans)]
    for a, b in sorted(outer, reverse=True):
        t = s[a:b]; t2 = strip_remap(t)
        if t2 != t: stats['remap=false removed'] += t.count('remap') - t2.count('remap')
        s = s[:a] + t2 + s[b:]
    # 2. whole-string method selectors
    def whole(m):
        srg = m.group(1); c, n, d = info[srg]
        if d and names_in_class[c][n] > 1:
            stats['selector given a descriptor (overloaded)'] += 1
            return '"' + n + d + '"'
        stats['selector'] += 1
        return '"' + n + '"'
    s = re.sub(r'"([mf]_\d+_)"', whole, s)
    # 3. everything else
    def rest(m):
        stats['identifier or inside a target'] += 1
        return info[m.group(1)][1]
    return tok.sub(rest, s)

files = 0
for root in roots:
    for d, _, fs in os.walk(root):
        for f in fs:
            src = os.path.join(d, f)
            dst = os.path.join(out, os.path.relpath(src, root))
            os.makedirs(os.path.dirname(dst), exist_ok=True)
            data = open(src, 'rb').read()
            if f.endswith('.java'):
                s = data.decode('utf-8')
                if tok.search(s):
                    files += 1
                    s = convert(s)
                if os.environ.get('STRIP_ALL') and (os.sep + 'mixin' + os.sep in src or '/mixin/' in src) and targets_vanilla(s):
                    # every mixin: the Mixin processor checks all names against vanilla (Forge-only members show up)
                    n = len(re.findall(r'remap\s*=\s*false', s))
                    for a, b in sorted(annotation_spans(s), reverse=True):
                        s = s[:a] + strip_remap(s[a:b]) + s[b:]
                    stats['remap=false removed (all mixins)'] += n - len(re.findall(r'remap\s*=\s*false', s))
                data = s.encode('utf-8')
            open(dst, 'wb').write(data)
print('files converted', files)
for k, v in stats.most_common(): print(f'{v:5d} {k}')
