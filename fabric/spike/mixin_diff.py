"""For every mixin on a Minecraft class: does what it names exist in vanilla 1.20.1 as it does in Forge 1.20.1?
Usage: mixin_diff.py <mojmap-named mixin sources> <forge named jar> <vanilla mojmap jar>"""
import os, re, sys, collections
sys.path.insert(0, os.path.dirname(__file__))
import classfile

src, forge_jar, vanilla_jar = sys.argv[1:4]
F = classfile.read_jar(forge_jar)
V = classfile.read_jar(vanilla_jar)
INJ = {'Inject', 'Redirect', 'ModifyArg', 'ModifyArgs', 'ModifyVariable', 'ModifyConstant', 'WrapOperation',
       'ModifyExpressionValue', 'ModifyReturnValue', 'WrapWithCondition', 'ModifyReceiver'}
ann = re.compile(r'@(\w+)\s*\(')

def spans(s):
    out = []
    for m in ann.finditer(s):
        i = m.end(); d = 1; q = False
        while i < len(s) and d:
            c = s[i]
            if q:
                if c == '\\': i += 1
                elif c == '"': q = False
            elif c == '"': q = True
            elif c == '(': d += 1
            elif c == ')': d -= 1
            i += 1
        out.append((m.group(1), m.start(), i))
    return out

def strip_comments(s):
    s = re.sub(r'/\*.*?\*/', lambda m: re.sub(r'[^\n]', ' ', m.group(0)), s, flags=re.S)
    return re.sub(r'//[^\n]*', '', s)

def targets(s, path):
    m = re.search(r'@Mixin\s*\(', s)
    if not m: return []
    arg = next(s[a:b] for n, a, b in spans(s) if a == m.start())
    imports = {i.split('.')[-1]: i for i in re.findall(r'^import\s+([\w.]+);', s, re.M)}
    wild = re.findall(r'^import\s+([\w.]+)\.\*;', s, re.M)
    out = [t.replace('.', '/') for t in re.findall(r'"([\w.$/]+)"', arg)]
    for simple in re.findall(r'([\w.]+)\.class', arg):
        head, *rest = simple.split('.')
        cands = []
        if head in imports: cands.append(imports[head].replace('.', '/') + ''.join('$' + r for r in rest))
        for w in wild: cands.append(w.replace('.', '/') + '/' + head + ''.join('$' + r for r in rest))
        if '.' in simple and head[0].islower(): cands.append(simple.replace('.', '/'))
        hit = next((c for c in cands if c in V or c in F), cands[0] if cands else simple)
        out.append(hit)
    return [t for t in out if t.startswith(('net/minecraft/', 'com/mojang/'))]

def methods_named(jar, cls, sel):
    if cls not in jar: return None
    ms = jar[cls][1]
    if '(' in sel: return [k for k in ms if k == sel]
    if sel.endswith('*'): return [k for k in ms if k.startswith(sel[:-1])]
    return [k for k in ms if k.startswith(sel + '(')]

def count(refs, tgt):
    owner, rest = (tgt[1:].split(';', 1) if tgt.startswith('L') and ';' in tgt else (None, tgt))
    if ':' in rest: name, desc = rest.split(':', 1)
    elif '(' in rest: name, desc = rest[:rest.index('(')], rest[rest.index('('):]
    else: name, desc = rest, None
    return sum(1 for op, o, n, d in refs if n == name and (owner is None or o == owner) and (desc is None or d == desc))

findings = collections.defaultdict(list)
touches = []
checked = collections.Counter()
for d, _, fs in os.walk(src):
    for f in fs:
        if not f.endswith('.java') or (os.sep + 'mixin' + os.sep) not in os.path.join(d, f) and '/mixin/' not in d.replace('\\', '/') + '/':
            continue
        path = os.path.join(d, f); rel = path.replace('\\', '/').split('/mixin/')[-1]
        whole = strip_comments(open(path, encoding='utf-8').read())
        starts = [m.start() for m in re.finditer(r'@Mixin\s*\(', whole)]
        header = whole[:starts[0]] if starts else ''
        for si, st in enumerate(starts):
          seg_end = starts[si + 1] if si + 1 < len(starts) else len(whole)
          s = header + whole[st:seg_end]
          ts = targets(s, path)
          if not ts: continue
          checked['mixins on Minecraft classes'] += 1
          for name, a, b in spans(s):
              body = s[a:b]
              if name in INJ:
                  sel = []
                  mm = re.search(r'method\s*=\s*(\{[^}]*\}|"[^"]*")', body)
                  if mm: sel = re.findall(r'"([^"]*)"', mm.group(1))
                  ats = []
                  for an, aa, ab in spans(body):
                      if an != 'At': continue
                      at = body[aa:ab]
                      tg = re.search(r'target\s*=\s*"([^"]*)"', at)
                      od = re.search(r'ordinal\s*=\s*(\d+)', at)
                      vv = re.search(r'(?:value\s*=\s*)?"(INVOKE|FIELD|INVOKE_ASSIGN|INVOKE_STRING|NEW|HEAD|RETURN|TAIL|CONSTANT|LOAD|STORE|JUMP)', at)
                      ats.append((vv.group(1) if vv else '?', tg.group(1) if tg else None, int(od.group(1)) if od else None))
                  line = s.count('\n', 0, a) + 1
                  for cls in ts:
                      for se in sel:
                          checked['injector selectors'] += 1
                          fm, vm = methods_named(F, cls, se), methods_named(V, cls, se)
                          if vm is None: continue
                          if vm:
                              touches.append((cls, se.split('(')[0], '@' + name + (' cancellable' if 'cancellable = true' in body else ''), rel))
                          if not vm:
                              findings['A. method missing in vanilla (Forge-only or Forge-renamed)'].append(f'{rel}:{line} @{name} {cls.split("/")[-1]}.{se}' + (' [in Forge]' if fm else ''))
                              continue
                          if fm is not None and '(' not in se and {k[len(se):] for k in fm} != {k[len(se):] for k in vm}:
                              findings['B. overloads differ (Forge added or changed a signature)'].append(f'{rel}:{line} @{name} {cls.split("/")[-1]}.{se}: Forge {sorted(k[len(se):] for k in fm)} vanilla {sorted(k[len(se):] for k in vm)}')
                          for kind, tg, od in ats:
                              if not tg or kind not in ('INVOKE', 'FIELD', 'INVOKE_ASSIGN'): continue
                              checked['@At targets'] += 1
                              for key in vm:
                                  vc = count(V[cls][1][key], tg)
                                  fc = count(F[cls][1][key], tg) if fm and key in F[cls][1] else None
                                  short = tg.split(';')[-1] if ';' in tg else tg
                                  if vc == 0:
                                      findings['C. @At target not called in the vanilla method'].append(f'{rel}:{line} @{name} {cls.split("/")[-1]}.{key.split("(")[0]} -> {tg.split(";")[0][1:].split("/")[-1]}.{short} (Forge: {fc})')
                                  elif od is not None and od >= vc:
                                      findings['D. ordinal past the vanilla count'].append(f'{rel}:{line} @{name} {cls.split("/")[-1]}.{key.split("(")[0]} -> {short} ordinal {od}, vanilla has {vc}, Forge {fc}')
                                  elif fc is not None and fc != vc:
                                      findings['E. call count differs (ordinal or @At without ordinal may land elsewhere)'].append(f'{rel}:{line} @{name} {cls.split("/")[-1]}.{key.split("(")[0]} -> {short}: vanilla {vc}, Forge {fc}' + (f', ordinal {od}' if od is not None else ', no ordinal: applies to all'))
              elif name in ('Shadow', 'Overwrite', 'Accessor', 'Invoker') or s[a:a + 8] == '@Shadow' or s[a:a + 10] == '@Overwrite':
                  pass
            # @Shadow / @Overwrite members (annotation with or without arguments)
          for m in re.finditer(r'@(Shadow|Overwrite)\b', s):
              kind = m.group(1); i = m.end()
              if s[i:].lstrip().startswith('('):
                  i = s.index('(', i); d = 0
                  while True:
                      d += s[i] == '('; d -= s[i] == ')'; i += 1
                      if d == 0: break
              decl = s[i:]
              cut = re.search(r'[;{(=]', decl)
              head_txt, delim = decl[:cut.start()], decl[cut.start()]
              head_txt = re.sub(r'@\w+(\s*\([^)]*\))?', ' ', head_txt)
              head_txt = re.sub(r'<[^<>]*(<[^<>]*>[^<>]*)*>', ' ', head_txt)
              words = re.findall(r'[\w$]+', head_txt)
              if not words: continue
              member = words[-1]
              line = s.count('\n', 0, m.start()) + 1
              for cls in ts:
                  if cls not in V: continue
                  fields, ms = V[cls]
                  if delim != '(':
                      checked['shadow fields'] += 1
                      if member not in fields:
                          findings['F. @Shadow field missing in vanilla'].append(f'{rel}:{line} {cls.split("/")[-1]}.{member}' + (' [in Forge]' if cls in F and member in F[cls][0] else ''))
                  else:
                      checked[f'{kind.lower()} methods'] += 1
                      if kind == 'Overwrite': touches.append((cls, member, '@Overwrite', rel))
                      if not any(k.startswith(member + '(') for k in ms):
                          findings[f'G. @{kind} method missing in vanilla'].append(f'{rel}:{line} {cls.split("/")[-1]}.{member}' + (' [in Forge]' if cls in F and any(k.startswith(member + '(') for k in F[cls][1]) else ''))
          for m in re.finditer(r'@(Accessor|Invoker)\s*(?:\(\s*(?:value\s*=\s*)?"(\w+)"[^)]*\))?[^;{]*?\s(\w+)\s*\(', s):
                kind, explicit, meth = m.groups()
                member = explicit or re.sub(r'^(get|set|is|invoke|call)', '', meth)
                member = member[:1].lower() + member[1:] if not explicit else member
                line = s.count('\n', 0, m.start()) + 1
                for cls in ts:
                    if cls not in V: continue
                    checked['accessors'] += 1
                    fields, ms = V[cls]
                    ok = member in fields if kind == 'Accessor' else any(k.startswith(member + '(') for k in ms)
                    if not ok:
                        findings[f'H. @{kind} target missing in vanilla'].append(f'{rel}:{line} {cls.split("/")[-1]}.{member}')

print('checked:', dict(checked))
for k in sorted(findings):
    print(f'\n== {k}: {len(findings[k])}')
    for x in findings[k]: print('  ', x)
if os.environ.get('TOUCHES'):
    import json
    json.dump(touches, open(os.environ['TOUCHES'], 'w'))
