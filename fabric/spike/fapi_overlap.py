"""Which Minecraft methods do both Fabric API 1.20.1 and our mixins change?
Usage: fapi_overlap.py <fabric-api jar> <mappings.tiny> <touches.json from mixin_diff>"""
import io, json, os, re, sys, zipfile, collections
fapi, tiny, touches_path = sys.argv[1:4]
cls_i2n, m_i2n = {}, {}
cur = None
for line in open(tiny, encoding='utf-8'):
    p = line.rstrip('\n').split('\t')
    if p[0] == 'c': cur = p[2]; cls_i2n[p[2]] = p[3]
    elif len(p) > 5 and p[0] == '' and p[1] == 'm': m_i2n[(cur, p[4])] = p[5]
fapi_targets = collections.defaultdict(set)
outer = zipfile.ZipFile(fapi)
for e in outer.namelist():
    if not (e.startswith('META-INF/jars/') and e.endswith('.jar')): continue
    mod = re.sub(r'-\d.*$', '', os.path.basename(e)[:-4])
    z = zipfile.ZipFile(io.BytesIO(outer.read(e)))
    for n in z.namelist():
        if not n.endswith('refmap.json'): continue
        for mixin, entries in json.loads(z.read(n)).get('mappings', {}).items():
            for key, val in entries.items():
                if key.startswith('L') and ';' in key: continue          # an @At target, not the method changed
                m = re.match(r'L([^;]+);([^(:]+)\(', val)
                if not m: continue
                c, meth = m.group(1), m.group(2)
                fapi_targets[(cls_i2n.get(c, c), m_i2n.get((c, meth), meth))].add(mod + ' ' + mixin.split('/')[-1])
ours = collections.defaultdict(set)
for cls, meth, kind, rel in json.load(open(touches_path)):
    ours[(cls, meth)].add(kind + ' ' + rel)
both = sorted(k for k in ours if k in fapi_targets)
import os
if os.environ.get('DEBUG'):
    for k in sorted(fapi_targets):
        if any(w in k[0] for w in ('LevelRenderer','GameRenderer','/Gui','Minecraft','ShaderInstance')): print('F', k)
    for k in sorted(ours):
        if any(w in k[0] for w in ('LevelRenderer','GameRenderer','/Gui','Minecraft','ShaderInstance')): print('O', k)
print(f'Fabric API changes {len(fapi_targets)} Minecraft methods; ours {len(ours)}; both: {len(both)}')
for k in both:
    kinds = ours[k]
    tag = 'OVERWRITE' if any(x.startswith('@Overwrite') for x in kinds) else ('CANCEL/REDIRECT' if any('cancellable' in x or x.startswith('@Redirect') for x in kinds) else 'inject')
    print(f'\n[{tag}] {k[0].split("/")[-1]}.{k[1]}')
    for x in sorted(kinds): print('   ours :', x)
    for x in sorted(fapi_targets[k]): print('   fapi :', x)
