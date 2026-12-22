import re, sys
from PIL import Image
dl, st = sys.argv[1], sys.argv[2]
VEC = '''<?xml version="1.0" encoding="utf-8"?>
<!-- %s logo (%s). Single colour; tinted per card in kaeru_credits_activity.xml. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="40dp" android:height="40dp"
    android:viewportWidth="%s" android:viewportHeight="%s">
    <path android:fillColor="#FFFFFFFF" android:pathData="%s" />
</vector>
'''
def path_of(f):
    return re.search(r'<path[^>]*\sd="([^"]+)"', open(f).read()).group(1)
SI = 'Simple Icons, CC0; trademark of its owner, shown for attribution only'
for src, out, name in [('kalilinux', 'kali', 'Kali Linux'), ('alpinelinux', 'alpine', 'Alpine Linux'),
                       ('parrotsecurity', 'parrot', 'Parrot Security'), ('lineageos', 'lineage', 'LineageOS')]:
    open(f'{st}/res/drawable/kaeru_credit_logo_{out}.xml', 'w').write(VEC % (name, SI, 24, 24, path_of(f'{dl}/{src}.svg')))
open(f'{st}/res/drawable/kaeru_credit_logo_athena.xml', 'w').write(VEC % ('Athena OS', 'char-white icon theme; trademark of its owner, shown for attribution only', 16, 16,
    path_of('/usr/share/icons/char-white/apps/symbolic/athena-symbolic.svg')))
# BlackArch: official artwork -> solid white mask of the opaque shape, TM mark cropped off.
im = Image.open(f'{dl}/blackarch.png').convert('RGBA')
a = im.getchannel('A').point(lambda v: 255 if v > 150 else 0)
a.paste(0, (330, 320, 480, 370))  # the TM
box = a.getbbox(); a = a.crop(box)
side = max(a.size) + 8
sq = Image.new('L', (side, side), 0); sq.paste(a, ((side - a.size[0]) // 2, (side - a.size[1]) // 2))
sq = sq.resize((160, 160), Image.LANCZOS)
outp = Image.new('RGBA', sq.size, (255, 255, 255, 0)); outp.putalpha(sq)
outp.save(f'{st}/res/drawable-nodpi/kaeru_credit_logo_blackarch.png', optimize=True)
print('ok', box)
