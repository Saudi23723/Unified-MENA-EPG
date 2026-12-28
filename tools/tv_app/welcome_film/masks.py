# the drawings the film is made of, as plain 8-bit masks (one file each) and a small table of texts
import numpy as np, cv2, json, struct
from PIL import Image, ImageDraw, ImageFont
W,H=1920,1080
def text(font,size,t,track=0):
    f=ImageFont.truetype(font,size); x=0; xs=[]
    for i,ch in enumerate(t):
        xs.append(x); x+=f.getlength(t[i:i+2])-f.getlength(t[i+1:i+2])+track if i+1<len(t) else f.getlength(ch)
    im=Image.new('L',(int(x)+80,int(size*1.6)),0); d=ImageDraw.Draw(im)
    for ch,px in zip(t,xs): d.text((40+px,size*.2),ch,font=f,fill=255)
    a=np.array(im); ys,xx=np.where(a>0); return a[ys.min():ys.max()+1,xx.min():xx.max()+1]
def full(a,cx=None,cy=None,x=None,y=None):
    o=np.zeros((H,W),np.uint8); h,w=a.shape; x=int(cx-w/2) if x is None else x; y=int(cy-h/2) if y is None else y; o[y:y+h,x:x+w]=a; return o
# the signature
sig=text('/tmp/wl/sig.ttf',392,'Saif Saudi'); print('sig',sig.shape); S=full(sig,cx=950,cy=556); S.tofile('sig.bin')
# the wordmark: SAUDI and .TV apart, same line
o='/tmp/wl/outfit800.ttf'; a=text(o,268,'SAUDI.TV',track=10); b=text(o,268,'SAUDI',track=10); print('mark',a.shape,b.shape)
M=full(a,cx=960,cy=372); x0=int(960-a.shape[1]/2); T=M.copy(); T[:,:x0+b.shape[1]+6]=0; M.tofile('mark.bin'); T.tofile('tv.bin'); print('mark at',x0,int(372-a.shape[0]/2),a.shape)
# how high the metal stands at every point: measured on a drawing four times as large, so that no edge comes out in steps
Z=4; big=text(o,268*Z,'SAUDI.TV',track=10*Z); hh=np.zeros((H*Z,W*Z),np.uint8); by=int((372-a.shape[0]/2)*Z); bx=x0*Z; hh[by:by+big.shape[0],bx:bx+big.shape[1]]=big
di=cv2.distanceTransform((hh>127).astype(np.uint8),cv2.DIST_L2,cv2.DIST_MASK_PRECISE)/Z; B=15.; hg=B*np.sin(np.clip(di/B,0,1)*np.pi/2); hg=cv2.GaussianBlur(hg,(0,0),1.7*Z); hg=cv2.resize(hg,(W,H),interpolation=cv2.INTER_AREA); hg.astype('<f4').tofile('high.bin'); print('height',hg.max(),'big',big.shape,'small',a.shape)
ys,xs=np.where(T>128); dot=xs.min(); print('dot x',dot, 'dot centre', xs[xs<dot+70].mean(), ys[xs<dot+70].mean())
# small texts
L=[]; import sys; NW=int(sys.argv[1]) if len(sys.argv)>1 else 200; RD=tuple(float(v) for v in sys.argv[2].split(',')) if len(sys.argv)>2 else (.10,.80,.50)
def put(name,a,cx,cy,col,t0,dur,dy,amp=1.0): a.tofile(name+'.bin'); L.append((name,a.shape[1],a.shape[0],int(cx-a.shape[1]/2),int(cy-a.shape[0]/2),*col,t0,dur,dy,amp))
R='/tmp/wl/f/outfit-%d.ttf'   # the logo's own family, in its lighter weights
w=text(R%300,110,'Welcome',1); n=text(R%NW,110,'GUEST',3); tot=w.shape[1]+44+n.shape[1]; base=690
put('wel',w,960-tot/2+w.shape[1]/2,base,(1.1,1.1,1.1),2.75,.8,42); put('nam',n,960+tot/2-n.shape[1]/2,base+(w.shape[0]-n.shape[0])/2,(.10,.80,.50),2.9,.8,42)
put('rdy',text(R%300,41,'Your entertainment is ready',2),960+26,806,RD,3.45,.7,0); put('ok',text(R%500,31,'Press OK to start',4),960,900,(1.1,1.1,1.1),3.9,.6,0)
p=np.zeros((86,text(R%500,31,'Press OK to start',4).shape[1]+124),np.uint8)
import cairocffi as cr
su=cr.ImageSurface(cr.FORMAT_A8,p.shape[1],86); c=cr.Context(su); r=39; x1,x2=r+4,p.shape[1]-r-4; c.arc(x2,43,r,-np.pi/2,np.pi/2); c.arc(x1,43,r,np.pi/2,3*np.pi/2); c.close_path(); c.set_line_width(3); c.set_source_rgba(1,1,1,1); c.stroke(); su.flush()
b_=np.frombuffer(su.get_data(),np.uint8).reshape(86,su.get_stride())[:,:p.shape[1]].copy(); put('pil',b_,960,900,(.30,.34,.38),3.9,.6,0)
# a tick before "ready"
su=cr.ImageSurface(cr.FORMAT_A8,40,36); c=cr.Context(su); c.set_line_width(4.2); c.move_to(4,19); c.line_to(14,29); c.line_to(35,6); c.set_source_rgba(1,1,1,1); c.stroke(); su.flush(); b_=np.frombuffer(su.get_data(),np.uint8).reshape(36,su.get_stride())[:,:40].copy(); rw=text(R%300,41,'Your entertainment is ready',2).shape[1]; put('tik',b_,960+26-rw/2-38,806,(.10,.80,.50),3.45,.7,0)
open('texts.txt','w').write('\n'.join(' '.join(str(v) for v in r) for r in L)); print(len(L),'texts')
