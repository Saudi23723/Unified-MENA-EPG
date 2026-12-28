# painted landscapes for the preview (made here, nobody's film)
import numpy as np, cv2
def ridge(w,seed,rough,oct=8):
    r=np.random.default_rng(seed); y=np.zeros(w,np.float32); a=1.0; n=3
    for _ in range(oct):
        p=r.random(n+3).astype(np.float32)*2-1; x=np.linspace(0,n,w,dtype=np.float32); i=x.astype(int); f=x-i; f=f*f*(3-2*f); y+=a*(p[i]*(1-f)+p[i+1]*f); a*=rough; n*=2
    return y
def scene(w,h,seed,pal,sun=(.62,.5),layers=6,water=.0):
    top,mid,low,far,near=[np.array(c[::-1],np.float32) for c in pal]; yy=np.linspace(0,1,h,dtype=np.float32)[:,None]; xx=np.linspace(0,1,w,dtype=np.float32)[None,:]
    t=np.clip(yy/.62,0,1); a=np.clip(t*2,0,1)[...,None]; b=np.clip(t*2-1,0,1)[...,None]; im=(top*(1-a)+mid*a)*(1-b)+low*b; im=np.repeat(im,w,1)
    d=np.sqrt(((xx-sun[0])*w/h)**2+(yy-sun[1])**2); im+=np.exp(-(d/.34)**1.4)[...,None]*np.array([40,95,150],np.float32)*.9; im+=np.clip((.047-d)/.004,0,1)[...,None]*np.array([150,190,215],np.float32)
    # thin clouds
    r=np.random.default_rng(seed+7); c=np.zeros((h,w),np.float32); a=1.
    for k in (3,6,12,24): c+=a*cv2.resize(r.random((k*2,k)).astype(np.float32),(w,h),interpolation=cv2.INTER_CUBIC); a*=.55
    c=np.clip((c-1.05)*1.6,0,1)*np.clip(1-yy*1.75,0,1); im=im*(1-c[...,None]*.35)+(low*.75+45)*c[...,None]*.35
    for i in range(layers):
        k=i/(layers-1); base=.50+.40*k**1.15; amp=.10*(1-k*.45); y=(base-amp*ridge(w,seed*31+i,.5 if i<layers-1 else .42))*h; col=far*(1-k)+near*k
        m=np.clip((np.arange(h,dtype=np.float32)[:,None]-y[None,:])/1.6+.5,0,1); dep=np.clip((np.arange(h,dtype=np.float32)[:,None]-y[None,:])/(h*.22),0,1)[...,None]
        haze=(low*.55+far*.45)*(1-k)+near*k; lay=col*(1-dep)+(haze*.55+col*.45)*dep; im=im*(1-m[...,None])+lay*m[...,None]
    im*=(1-.42*np.clip(((xx-.5)**2*1.5+(yy-.5)**2*1.4)*1.7,0,1))[...,None]; im+=np.random.default_rng(1).normal(0,2.2,(h,w,1)).astype(np.float32); return np.clip(im,0,255).astype(np.uint8)
P=[((18,30,62),(120,84,104),(240,164,96),(128,96,112),(14,18,30)),((10,28,54),(48,92,118),(170,190,176),(78,112,122),(8,18,24)),((40,20,50),(150,62,82),(246,150,92),(140,72,86),(24,12,24)),((16,40,74),(92,140,170),(232,214,176),(120,140,140),(18,28,26)),((8,14,34),(26,46,84),(92,112,140),(44,62,92),(6,9,18)),((60,40,30),(176,120,72),(250,208,140),(170,120,82),(40,24,16)),((14,36,40),(60,120,110),(214,206,150),(84,120,104),(10,24,22))]
cv2.imwrite('bg.jpg',scene(1920,1080,5,P[0],(.40,.50),7),[1,94])
for i in range(8): cv2.imwrite('t%d.jpg'%i,scene(480,270,20+i*3,P[(i+1)%len(P)],(.3+.09*(i*5%6),.46),5),[1,92])
s=np.vstack([cv2.resize(cv2.imread('bg.jpg'),(1440,810)),np.vstack([np.hstack([cv2.resize(cv2.imread('t%d.jpg'%(r*4+c)),(360,202)) for c in range(4)]) for r in range(2)])]); cv2.imwrite('scenes.jpg',s,[1,88])
