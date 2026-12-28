# the credit line, all in one calligraphy: credit.py <font.ttf> <size of the name> <thicker by px> <outdir>
import sys,shutil,os,numpy as np,cv2
font,size,fat,out=sys.argv[1],int(sys.argv[2]),float(sys.argv[3]),sys.argv[4]; ratio=float(sys.argv[5]) if len(sys.argv)>5 else .74
src=open('/tmp/film/masks.py').read().split('# the signature')[0]; exec(src)
from PIL import ImageFont,Image,ImageDraw
font2=sys.argv[6] if len(sys.argv)>6 else font
def line(t,sz,font=font):                                   # one run of the font (its own joins), with the baseline kept
    k=3; f=ImageFont.truetype(font,sz*k); b=f.getbbox(t,anchor='ls'); im=Image.new('L',(b[2]-b[0]+12*k,b[3]-b[1]+12*k),0); ImageDraw.Draw(im).text((6*k-b[0],6*k-b[1]),t,font=f,fill=255,anchor='ls',stroke_width=int(round(fat*k/2))); a=np.array(im); w,h=-(-a.shape[1]//k),-(-a.shape[0]//k); a=cv2.copyMakeBorder(a,0,h*k-a.shape[0],0,w*k-a.shape[1],cv2.BORDER_CONSTANT); return cv2.resize(a,(w,h),interpolation=cv2.INTER_AREA),6-b[1]/k
A,ya=line('Created by',int(size*ratio),font2); B,yb=line('Saif Saudi',size); gap=int(size*.26); up=int(np.ceil(max(ya,yb))); dn=int(np.ceil(max(A.shape[0]-ya,B.shape[0]-yb))); m=np.zeros((up+dn+2,A.shape[1]+gap+B.shape[1]),np.uint8)
y=int(up-ya); m[y:y+A.shape[0],:A.shape[1]]=A; y=int(up-yb); m[y:y+B.shape[0],A.shape[1]+gap:]=np.maximum(m[y:y+B.shape[0],A.shape[1]+gap:],B)
ys,xs=np.where(m>8); m=m[ys.min():ys.max()+1,xs.min():xs.max()+1]; base=up-ys.min()
rows=[l.split() for l in open('/tmp/film/texts.txt').read().splitlines()]; os.makedirs(out,exist_ok=True); o=[]
for r in rows:
    if r[0] in('dev','sg2','cre'): continue
    r[4]=str(int(r[4])+{'wel':-32,'nam':-32,'rdy':-44,'tik':-44,'ok':-52,'pil':-52}[r[0]]); o.append(r)
yb0=1006                                         # where the line of writing stands on the screen
o.append(['cre',m.shape[1],m.shape[0],int(960-m.shape[1]/2),int(yb0-base),.60,.98,.82,3.75,1.35,0,1.0]); m.tofile(out+'/cre.bin')
for n in os.listdir('/tmp/film'):
    if n.endswith('.bin') and n not in('dev.bin','sg2.bin','cre.bin'): shutil.copy('/tmp/film/'+n,out)
shutil.copy('/tmp/film/film',out); open(out+'/texts.txt','w').write('\n'.join(' '.join(map(str,r)) for r in o)); print(os.path.basename(font),m.shape,'top',int(yb0-base),'bottom',int(yb0-base)+m.shape[0])
