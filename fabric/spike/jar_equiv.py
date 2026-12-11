"""Are two builds of the same mixins equivalent at run time? Compares each class's code (constant pool numbering aside)
and the names each Mixin annotation ends up asking for (an annotation string resolved through that jar's refmap).
Usage: jar_equiv.py <dir a> <dir b> <list of changed files> <javap>"""
import json, os, re, subprocess, sys
a, b, listing, javap = sys.argv[1:5]
files = [l.strip() for l in open(listing) if l.strip().endswith('.class')]
import glob
refs = {}
for d in (a, b):
    merged = {}
    for f in glob.glob(os.path.join(d, '*.refmap.json')):
        merged.update(json.load(open(f))['mappings'])
    refs[d] = merged

def dump(d, rel):
    out = subprocess.run([javap, '-c', '-p', '-v', os.path.join(d, rel)], capture_output=True, text=True, encoding='utf-8', errors='replace').stdout
    code, anns, in_ann, depth = [], [], False, 0
    for line in out.splitlines():
        if re.match(r'\s+#\d+ = ', line) or line.startswith(('Classfile', '  Last modified', '  SHA-256', '  MD5', 'Constant pool')):
            continue
        if 'RuntimeInvisibleAnnotations' in line or 'RuntimeVisibleAnnotations' in line or 'RuntimeInvisibleParameterAnnotations' in line:
            in_ann = True; continue
        if in_ann:
            if re.match(r'\s{0,4}\S', line) and not re.match(r'\s+\d+:', line) and not line.strip().startswith(('org.', 'net.', 'com.', ')', '[', '"')) and '=' not in line:
                in_ann = False
            else:
                anns.extend(re.findall(r'"((?:[^"\\]|\\.)*)"', line))
                continue
        line = re.sub(r'#\d+(\.#\d+)?', '#', line)
        line = re.sub(r'vulkanmod\$', '', line)
        line = re.sub(r'^\s+line \d+: \d+', '', line)
        if re.match(r'^\s+\d+\s+\d+\s+\d+\s+\S+\s+\S+$', line): continue     # local variable names
        line = re.sub(r'\s+', ' ', line)
        if 'LineNumberTable' in line or not line.strip(): continue
        code.append(line)
    return code, anns

def resolve(d, rel, s):
    m = refs[d].get(rel[:-6], {})
    r = m.get(s, s)
    k = re.match(r'^L[^;]+;([^(:]+)', r)
    return k.group(1) if k else r

bad = 0
for rel in files:
    ca, aa = dump(a, rel); cb, ab = dump(b, rel)
    ra = sorted(resolve(a, rel, s) for s in aa); rb = sorted(resolve(b, rel, s) for s in ab)
    # remap=false shows up only as a boolean, not a string: the strings left must ask for the same members
    code_same = [l for l in ca if 'remap' not in l] == [l for l in cb if 'remap' not in l]
    if not code_same or ra != rb:
        bad += 1
        print('DIFF', rel, 'code' if not code_same else '', 'annotations' if ra != rb else '')
        if ra != rb:
            sa, sb = set(ra), set(rb)
            for x in sorted(sa - sb)[:6]: print('    base only:', x[:200])
            for x in sorted(sb - sa)[:6]: print('    conv only:', x[:200])
        if not code_same:
            import difflib
            for l in list(difflib.unified_diff([l for l in ca if 'remap' not in l], [l for l in cb if 'remap' not in l], lineterm='', n=0))[2:14]: print('    ', l[:200])
print(f'{len(files)} classes compared, {bad} differ')
