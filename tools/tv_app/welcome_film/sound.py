# the film's own sound, made here from nothing: two sweeps of air, a rise, the letters locking, a warm chord, a glint
import numpy as np, wave
SR=48000; T=6.2; N=int(SR*T); t=np.arange(N)/SR; rng=np.random.default_rng(7); TB,TI=.18,2.05
L=np.zeros(N); R=np.zeros(N)
def add(x,at,pan=0.,g=1.):
    i=int(at*SR); n=min(len(x),N-i); a=(pan+1)*np.pi/4; L[i:i+n]+=x[:n]*np.cos(a)*g; R[i:i+n]+=x[:n]*np.sin(a)*g
def sm(x): x=np.clip(x,0,1); return x*x*(3-2*x)
def band(n,f0,f1,q=.9):                       # noise through a moving band-pass (state variable filter)
    x=rng.standard_normal(n); f=np.geomspace(f0,f1,n); o=np.zeros(n); lo=bp=0.; k=2*np.sin(np.pi*f/SR); d=1/q
    for i in range(n): lo+=k[i]*bp; hi=x[i]-lo-d*bp; bp+=k[i]*hi; o[i]=bp
    return o
# the two streams, turning round the listener
n=int((TI-TB+.10)*SR); u=np.linspace(0,1,n)
for s,(f0,f1) in enumerate(((260,2600),(420,3800))):
    x=band(n,f0,f1,2.2)*(.10+.90*u**2.0)*sm(u/.12)*(1-sm((u-.965)/.035)); th=5.2*u*(TI-TB)+s*np.pi; p=(np.sin(th)+1)*np.pi/4; i=int(TB*SR); L[i:i+n]+=x*np.cos(p)*.30; R[i:i+n]+=x*np.sin(p)*.30
# the rise under them
f=110*2**(1.0*u**1.6); ph=2*np.pi*np.cumsum(f)/SR; r=sum(np.sin(ph*k*(1+d))/k for k in(1,2,3) for d in(-.004,.004)); add(r*u**2.4*(1-sm((u-.97)/.03)),TB,0,.075)
sub=np.sin(2*np.pi*np.cumsum(np.linspace(36,62,n))/SR)*u**2; add(sub*(1-sm((u-.97)/.03)),TB,0,.20)
def bell(f,d,a=1.):
    m=int(d*SR); w=np.arange(m)/SR; return a*(np.sin(2*np.pi*f*w)*np.exp(-w*4.2/d)+.35*np.sin(2*np.pi*f*2.76*w)*np.exp(-w*8/d)+.14*np.sin(2*np.pi*f*5.4*w)*np.exp(-w*14/d))*np.minimum(1,w/.002)
S=[1174.7,1318.5,1480,1760,1975.5,2349.3,2637]
for k in range(34): a=(k/34)**.72; add(bell(S[rng.integers(7)]*(1 if a<.6 else 2),.5+.5*rng.random()),TB+.15+a*(TI-TB-.25),rng.uniform(-.85,.85),.010+.020*a)
# the letters lock
m=int(2.6*SR); w=np.arange(m)/SR; boom=np.sin(2*np.pi*np.cumsum(39+74*np.exp(-w*9))/SR)*np.exp(-w*1.75)*np.minimum(1,w/.003); add(np.tanh(boom*1.7),TI,0,.62)
nz=rng.standard_normal(int(.5*SR)); k=np.exp(-np.arange(200)/22.); nz=np.convolve(nz,k/k.sum(),'same'); add(nz*np.exp(-np.arange(len(nz))/SR*13),TI,0,.85)
for q,(fr,d,g) in enumerate(((587.3,2.4,.11),(880,2.0,.08),(1621,1.5,.055),(3171,1.0,.035),(5244,.7,.020))): add(bell(fr,d),TI,(-.3,.3,-.5,.5,0)[q],g)
# the warm chord it leaves behind
m=int((T-TI)*SR); w=np.arange(m)/SR; env=sm(w/.35)*np.exp(-w*.34)
for q,(fr,g) in enumerate(((73.42,.17),(110,.13),(146.83,.12),(185,.085),(220,.075),(329.63,.055),(440,.030))):
    for d,pn in((-.0022,-.55),(.0,.0),(.0025,.55)): x=np.sin(2*np.pi*fr*(1+d)*w+rng.random()*6.28)+.28*np.sin(4*np.pi*fr*(1+d)*w)+.10*np.sin(6*np.pi*fr*(1+d)*w); add(x*env,TI,pn,g*.55)
# the name comes, and the glint on the dot
add(bell(1480,1.8),2.80,-.25,.035); add(bell(2217.5,1.6),2.95,.25,.030); add(bell(3520,1.5),TI+1.46,.1,.040); add(bell(5274,1.2),TI+1.52,.2,.022)
# the pen writes the name: a thin breath going from left to right, a few glints, and a small bell when it stops
wt,wd=3.75,1.35; n=int(wd*SR); u=np.linspace(0,1,n); x=band(n,2600,5600,2.6)*sm(u/.12)*(1-sm((u-.88)/.12)); p=(.18+.64*u)*np.pi/2; i=int(wt*SR); L[i:i+n]+=x*np.cos(p)*.035; R[i:i+n]+=x*np.sin(p)*.035
for q,(at,fr) in enumerate(((.10,1760),(.42,1975.5),(.70,2349.3),(.98,2637),(1.22,2960))): add(bell(fr,.9),wt+at,-.6+1.2*at/wd,.013)
add(bell(1174.7,2.0),wt+1.33,.25,.034); add(bell(1760,1.8),wt+1.36,.35,.026)
# a hall round all of it
m=int(2.6*SR); w=np.arange(m)/SR; F=np.fft.rfft; nf=1<<int(np.ceil(np.log2(N+m)))
out=[]
for x in(L,R):
    ir=rng.standard_normal(m)*np.exp(-w*2.5)*np.minimum(1,w/.012); k=np.exp(-np.arange(64)/5.); ir=np.convolve(ir,k/k.sum(),'same'); ir/=np.sqrt((ir**2).sum()); y=np.fft.irfft(F(x,nf)*F(ir,nf),nf)[:N]; out.append(x*.80+y*.46)
o=np.stack(out,1); o*=(1-sm((t-(T-.75))/.75))[:,None]; o=np.tanh(o/np.abs(o).max()*1.5)/np.tanh(1.5)*.80
wv=wave.open('sound.wav','wb'); wv.setnchannels(2); wv.setsampwidth(2); wv.setframerate(SR); wv.writeframes((o*32767).astype('<i2').tobytes()); wv.close()
print('peak at',round(float(np.abs(o).max(1).argmax()/SR),2),'s; loudness by half second',[round(float(20*np.log10(np.sqrt((o[int(a*SR):int((a+.5)*SR)]**2).mean())+1e-9)),1) for a in np.arange(0,6,.5)])
