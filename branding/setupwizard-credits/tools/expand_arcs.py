import re, sys
NUM = re.compile(r'[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?')
def tokens(d):
    i = 0; out = []
    while i < len(d):
        c = d[i]
        if c.isalpha(): out.append(c); i += 1
        elif c in ' ,\t\n': i += 1
        else:
            m = NUM.match(d, i); out.append(m.group(0)); i = m.end()
    return out
def expand(d):
    t = tokens(d); res = []; cmd = None; i = 0
    while i < len(t):
        if t[i].isalpha(): cmd = t[i]; res.append(cmd); i += 1; continue
        if cmd in 'aA':
            # rx ry rot flag flag x y ; flags may be glued: "01", "11.5"
            rx, ry, rot = t[i], t[i+1], t[i+2]; i += 3
            flags = []
            while len(flags) < 2:
                tok = t[i]
                if tok[0] in '01' and len(flags) < 2:
                    flags.append(tok[0]); rest = tok[1:]
                    if rest: t[i] = rest
                    else: i += 1
                else: raise SystemExit('bad arc at %d' % i)
            x, y = t[i], t[i+1]; i += 2
            res += [rx, ry, rot, flags[0], flags[1], x, y]
        else:
            res.append(t[i]); i += 1
    s = ''
    for tok in res:
        s += tok if tok.isalpha() else ' ' + tok
    return s.replace('  ', ' ').strip()
f = sys.argv[1]; x = open(f).read()
d = re.search(r'pathData="([^"]+)"', x).group(1)
open(f, 'w').write(x.replace(d, expand(d)))
