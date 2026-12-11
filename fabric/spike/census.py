"""Sorts a javac log from the Fabric census compile into kinds of error. Usage: census.py <gradle log>"""
import re, sys, collections

log = open(sys.argv[1], encoding='utf-8', errors='replace').read().splitlines()
head = re.compile(r'^(.*?[\\/](?:src[\\/])?(main|vulkanfix|fabric)[\\/](?:java[\\/])?(net[\\/].*?\.java)):(\d+): (error|warning): (.*)$')
errors = []
i = 0
while i < len(log):
    m = head.match(log[i])
    if m:
        ctx = []
        j = i + 1
        while j < len(log) and not head.match(log[j]) and not log[j].startswith('> Task') and len(ctx) < 8:
            ctx.append(log[j]); j += 1
        errors.append((m.group(2), m.group(3).replace('\\', '/'), int(m.group(4)), m.group(5), m.group(6), ctx))
    i += 1

def kind(msg, ctx):
    blob = msg + ' ' + ' '.join(ctx)
    if re.search(r'package (net\.minecraftforge|net\.neoforged|cpw\.mods)[\w.]* does not exist', blob): return 'forge import'
    if 'does not exist' in msg and 'package' in msg: return 'other missing package: ' + re.search(r'package ([\w.]+)', msg).group(1)
    if 'cannot find symbol' in msg:
        sym = next((c.strip() for c in ctx if c.strip().startswith('symbol:')), '')
        loc = next((c.strip() for c in ctx if c.strip().startswith('location:')), '')
        return 'cannot find symbol | ' + sym + ' | ' + loc
    if 'has private access' in msg or 'is not public' in msg or 'has protected access' in msg: return 'access: ' + msg
    if 'cannot be applied' in msg or 'no suitable' in msg or 'incompatible types' in msg or 'does not override' in msg or 'is not abstract' in msg: return 'signature: ' + msg[:110]
    return 'other: ' + msg[:110]

errs = [e for e in errors if e[3] == 'error']
warns = [e for e in errors if e[3] == 'warning']
print('errors', len(errs), 'in', len({e[1] for e in errs}), 'files; warnings', len(warns))
byset = collections.Counter(e[0] for e in errs)
print('by source set', dict(byset))
kinds = collections.Counter(); files = collections.defaultdict(set)
for s, f, l, t, msg, ctx in errs:
    k = kind(msg, ctx); kinds[k] += 1; files[k].add(f)
coarse = collections.Counter(); coarse_files = collections.defaultdict(set)
for k, n in kinds.items():
    c = k.split(':')[0].split(' | ')[0]
    coarse[c] += n; coarse_files[c] |= files[k]
print('\n== coarse')
for c, n in coarse.most_common(): print(f'{n:5d}  {len(coarse_files[c]):4d} files  {c}')
print('\n== detail (top 70)')
for k, n in kinds.most_common(70): print(f'{n:5d}  {len(files[k]):3d} files  {k[:200]}')
print('\n== files with errors')
perfile = collections.Counter(e[1] for e in errs)
for f, n in perfile.most_common(80): print(f'{n:5d}  {f}')
print('\n== warning kinds (top 25)')
wk = collections.Counter(re.sub(r"[`'\"][^`'\"]*[`'\"]", "'..'", w[4])[:120] for w in warns)
for k, n in wk.most_common(25): print(f'{n:5d}  {k}')
