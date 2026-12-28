import sys,json,io,os
sys.path.insert(0,'/tmp/q')
from table import T
from playwright.sync_api import sync_playwright
from PIL import Image
D='/tmp/m2/logos/quran'; os.makedirs(D,exist_ok=True); tot=0; S=Image.new('RGB',(8*206,((len(T)+7)//8)*120),(22,40,74))
with sync_playwright() as p:
    b=p.chromium.launch(executable_path="/usr/bin/google-chrome",args=["--no-sandbox","--allow-file-access-from-files"]); g=b.new_page(viewport={"width":496,"height":280}); g.goto("file:///tmp/q/card.html"); g.evaluate("document.fonts.load('700 60px Mes','عبد')"); g.wait_for_timeout(300)
    for i,(k,n,rx) in enumerate(T):
        g.evaluate("a=>put(a[0],'Mes')",[n]); im=Image.open(io.BytesIO(g.screenshot(omit_background=True))).convert('RGBA').resize((400,226),Image.LANCZOS); f=f'{D}/{k}.webp'; im.save(f,'WEBP',quality=90,method=6); tot+=os.path.getsize(f)
        a=Image.open(f).convert('RGBA').resize((198,112),Image.LANCZOS); S.paste(a,((i%8)*206+4,(i//8)*120+4),a)
    b.close()
json.dump([[k,rx] for k,n,rx in T if rx],open(f'{D}/table.json','w'),ensure_ascii=False,separators=(',',':')); S.save('/tmp/q/all.jpg',quality=88); print(len(T),'logos',tot//1024,'KB')
