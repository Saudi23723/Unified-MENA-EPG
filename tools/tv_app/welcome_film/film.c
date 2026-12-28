#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include <stdint.h>
#define W 1920
#define H 1080
#define NP 170000
typedef float f;
static f *F,*G; static uint8_t *SIG,*MARK,*TV,*OUT; static f *BG,*VIG;
static const f FPS=30, W0=.78f,W1=2.55f, SW0=2.46f,SW1=2.98f, TB=.18f, TI=2.05f, END=14.0f;
static uint32_t sd=1234567; static inline f R(){sd^=sd<<13;sd^=sd>>17;sd^=sd<<5;return (sd>>8)*(1.f/16777216.f);} static inline f RN(){return (R()+R()+R()+R()-2)*1.0f;}
static inline f cl(f v,f a,f b){return v<a?a:v>b?b:v;} static inline f sm(f x){x=cl(x,0,1);return x*x*(3-2*x);} static inline f sm5(f x){x=cl(x,0,1);return x*x*x*(x*(x*6-15)+10);} static inline f eo(f x){x=cl(x,0,1);x=1-x;return 1-x*x*x*x;}
static uint8_t* rd(const char*n,size_t z){FILE*q=fopen(n,"rb");uint8_t*b=malloc(z);if(!q||fread(b,1,z,q)!=z){fprintf(stderr,"cannot read %s\n",n);exit(1);}fclose(q);return b;}
static inline void add(int x,int y,f r,f g,f b){if((unsigned)x>=W||(unsigned)y>=H)return;f*p=F+3*(y*W+x);p[0]+=r;p[1]+=g;p[2]+=b;}
static inline void spl(f x,f y,f r,f g,f b){int X=(int)floorf(x),Y=(int)floorf(y);if(X<0||Y<0||X>=W-1||Y>=H-1)return;f u=x-X,v=y-Y;f*p=F+3*(Y*W+X);f a=(1-u)*(1-v),c=u*(1-v),d=(1-u)*v,e=u*v;p[0]+=r*a;p[1]+=g*a;p[2]+=b*a;p[3]+=r*c;p[4]+=g*c;p[5]+=b*c;p+=3*W;p[0]+=r*d;p[1]+=g*d;p[2]+=b*d;p[3]+=r*e;p[4]+=g*e;p[5]+=b*e;}
static void streak(f x0,f y0,f x1,f y1,f r,f g,f b){f d=hypotf(x1-x0,y1-y0);int n=(int)(d/1.4f)+1;if(n>40)n=40;f k=1.f/n;for(int i=0;i<n;i++){f a=(i+.5f)*k;spl(x0+(x1-x0)*a,y0+(y1-y0)*a,r*k,g*k,b*k);}}
static void blob(f cx,f cy,f s,f r,f g,f b){int q=(int)(s*3.2f)+1;f k=-.5f/(s*s);for(int y=(int)cy-q;y<=(int)cy+q;y++)for(int x=(int)cx-q;x<=(int)cx+q;x++){f e=expf(k*((x-cx)*(x-cx)+(y-cy)*(y-cy)));add(x,y,r*e,g*e,b*e);}}
/* a light source as a lens sees it: a core, a halo, a long flat streak */
static void flare(f x,f y,f p){blob(x,y,2.6f,9*p,9.5f*p,9.5f*p);blob(x,y,11,.75f*p,1.25f*p,1.1f*p);blob(x,y,42,.07f*p,.16f*p,.135f*p);
 for(int j=-9;j<=9;j++){f w=expf(-j*j/7.f);for(int i=-760;i<=760;i++){f e=w*expf(-fabsf(i)/150.f)*.55f*p;add((int)x+i,(int)y+j,e*.45f,e*.95f,e);}}
 for(int j=-46;j<=46;j++)for(int i=-1;i<=1;i++){f e=expf(-fabsf(j)/13.f)*(i?.35f:1)*.8f*p;add((int)x+i,(int)y+j,e,e,e);}}
/* ---- ink with the moment each pixel is written */
typedef struct{short x,y;f a,t;}Ink; static Ink*K;static int nk=0,nsig=0;
static int cmpi(const void*a,const void*b){f p=((Ink*)a)->t,q=((Ink*)b)->t;return p<q?-1:p>q;}
static void order(){
 int *lab=calloc(W*H,4),*dist=malloc(W*H*4),nl=0; int *q=malloc(W*H*4*4); typedef struct{int mx,sx,sy,max,n,r;}C; C c[64];
 for(int i=0;i<W*H;i++)dist[i]=1<<30;
 for(int x=0;x<W;x++)for(int y=0;y<H;y++){int i=y*W+x;if(SIG[i]<90||lab[i])continue;if(nl>=63)continue;nl++;C*k=&c[nl];k->mx=x;k->sx=x;k->sy=y;k->max=0;k->n=0;k->r=x;int a=0,b=0;q[b++]=i;lab[i]=nl;while(a<b){int j=q[a++],X=j%W,Y=j/W;k->n++;if(X>k->r)k->r=X;for(int d=0;d<9;d++){int U=X+d%3-1,V=Y+d/3-1;if(U<0||V<0||U>=W||V>=H)continue;int m=V*W+U;if(SIG[m]>=90&&!lab[m]){lab[m]=nl;q[b++]=m;}}}}
 /* distance along the ink from the start of each piece (bucket queue, steps 5 and 7) */
 for(int l=1;l<=nl;l++){static int *bk[12000];static int bn[12000],bc[12000];memset(bn,0,sizeof bn);int s=c[l].sy*W+c[l].sx;
  #define PUSH(d,i) {if((d)<12000){if(bn[d]==bc[d]){bc[d]=bc[d]?bc[d]*2:64;bk[d]=realloc(bk[d],bc[d]*4);}bk[d][bn[d]++]=i;}}
  dist[s]=0;PUSH(0,s);for(int d=0;d<12000;d++)for(int z=0;z<bn[d];z++){int j=bk[d][z];if(dist[j]!=d)continue;if(d>c[l].max)c[l].max=d;int X=j%W,Y=j/W;for(int e=0;e<9;e++){if(e==4)continue;int U=X+e%3-1,V=Y+e/3-1;if(U<0||V<0||U>=W||V>=H)continue;int m=V*W+U;if(lab[m]!=l)continue;int nd=d+((e%2)?5:7);if(nd<dist[m]){dist[m]=nd;PUSH(nd,m);}}}}
 /* the pieces in the order a hand writes them: left to right, a dot after the word it stands on */
 int o[64];for(int i=1;i<=nl;i++)o[i]=i; for(int i=1;i<=nl;i++)for(int j=i+1;j<=nl;j++){int A=c[o[i]].n<900?c[o[i]].mx+250:c[o[i]].mx,B=c[o[j]].n<900?c[o[j]].mx+250:c[o[j]].mx;if(B<A){int t=o[i];o[i]=o[j];o[j]=t;}}
 f tot=0;for(int i=1;i<=nl;i++)tot+=c[i].max+60; f t0[64],sp=(W1-W0)/tot,at=W0;for(int i=1;i<=nl;i++){t0[o[i]]=at;at+=(c[o[i]].max+60)*sp;fprintf(stderr,"piece %d: x %d-%d, %d px, long %d, at %.2f\n",o[i],c[o[i]].mx,c[o[i]].r,c[o[i]].n,c[o[i]].max,t0[o[i]]);}
 K=malloc(sizeof(Ink)*900000);
 for(int i=0;i<W*H;i++)if(SIG[i]>6){int l=lab[i],d=l?dist[i]:1<<30;if(!l){for(int e=0;e<25;e++){int X=i%W+e%5-2,Y=i/W+e/5-2;if(X<0||Y<0||X>=W||Y>=H)continue;int m=Y*W+X;if(lab[m]&&dist[m]<d){d=dist[m];l=lab[m];}}}if(!l||d>=1<<30)continue;K[nk++]=(Ink){i%W,i/W,SIG[i]/255.f,t0[l]+d*sp};}
 nsig=nk;free(lab);free(dist);free(q);
}
static f bz(f a,f b,f c,f d,f t){f s=1-t;return s*s*s*a+3*s*s*t*b+3*s*t*t*c+t*t*t*d;}
static f PX[4000],PY[4000];static int npp=0;static f PL[4000];
static void swoosh(){ /* the line under the name, in one move */
 f q[3][8]={{1640,640,1760,770,1240,822,800,800},{800,800,520,786,470,742,600,732},{600,732,900,710,1400,770,2060,610}};
 for(int s=0;s<3;s++)for(int i=0;i<900;i++){f t=i/900.f;PX[npp]=bz(q[s][0],q[s][2],q[s][4],q[s][6],t);PY[npp]=bz(q[s][1],q[s][3],q[s][5],q[s][7],t);npp++;}
 PL[0]=0;for(int i=1;i<npp;i++)PL[i]=PL[i-1]+hypotf(PX[i]-PX[i-1],PY[i]-PY[i-1]);
 f*al=calloc(W*H,4),*tt=malloc(W*H*4);for(int i=0;i<npp;i++){f u=PL[i]/PL[npp-1],r=.7f+3.1f*powf(sinf(3.14159f*cl(u*1.02f,0,1)),.8f);if(u>.93f)r*=cl((1-u)/.07f,0,1);for(int y=(int)PY[i]-6;y<=(int)PY[i]+6;y++)for(int x=(int)PX[i]-6;x<=(int)PX[i]+6;x++){if(x<0||y<0||x>=W||y>=H)continue;f a=cl(r+.5f-hypotf(x-PX[i],y-PY[i]),0,1);int m=y*W+x;if(a>al[m]){if(al[m]==0)tt[m]=SW0+(SW1-SW0)*powf(u,.85f);al[m]=a;}}}
 for(int i=0;i<W*H;i++)if(al[i]>.02f)K[nk++]=(Ink){i%W,i/W,al[i],tt[i]};free(al);free(tt);
}
/* ---- the letters: a rounded edge, so they catch the light */
static f *NX,*NY,*NZ,*EX; static int mx0=1e9,my0=1e9,mx1=0,my1=0;
/* the light passes over the letters again and again while the screen waits */
static f again(f a){return a>5.6f?fmodf(a-5.6f,3.9f):a;}
static void relief(){
 f*d=malloc(W*H*4),*h=calloc(W*H,4),*t=calloc(W*H,4);for(int i=0;i<W*H;i++){d[i]=MARK[i]>127?1e6f:0;if(MARK[i]){int x=i%W,y=i/W;if(x<mx0)mx0=x;if(x>mx1)mx1=x;if(y<my0)my0=y;if(y>my1)my1=y;}}
 {FILE*q=fopen("high.bin","rb");if(!q||fread(h,4,W*H,q)!=W*H){fprintf(stderr,"no high.bin\n");exit(1);}fclose(q);}
 for(int y=2;y<H-2;y++)for(int x=2;x<W-2;x++){int i=y*W+x;f gx=(h[i+1]-h[i-1])*.62f,gy=(h[i+W]-h[i-W])*.62f,l=1/sqrtf(gx*gx+gy*gy+1);NX[i]=-gx*l;NY[i]=-gy*l;NZ[i]=l;}
 /* the side of the letters, 15 px deep */
 for(int k=15;k>=1;k--)for(int y=k;y<H;y++)for(int x=0;x<W;x++){int s=(y-k)*W+x;if(MARK[s]){f v=MARK[s]/255.f*(1.02f-k/15.f*.86f);int i=y*W+x;if(v>EX[i])EX[i]=v;}}
 free(d);free(h);free(t);
}
typedef struct{f x,y,z,a;}V3; typedef struct{f sx,sy,tx,ty,tz,dx,dy,dz,rr,ph,dl,br;uint8_t tv;}P; static P*pt;
static inline V3 where(P*p,f t){f u=t-TB;if(u<0)u=0;f k=1-expf(-u*3.1f),e=sm5((u-p->dl)/.86f);
 /* the streams: a double helix closing on the letters; dx = which one, dz = how far along it, rr = how far off its line */
 f th=p->dz*5.2f+u*3.4f+(p->dx>0?3.14159f:0),far=1-sm(u/1.75f),ra=70+560*far*far+p->rr*(.35f+far);
 f ax=(p->dz-.5f)*2300*(1.0f-.30f*sm(u/1.4f))*(1)+p->dx*far*260,ay=ra*sinf(th)*.62f+26*sinf(p->ph*9+u*3)+(p->dy)*p->rr*.6f,az=ra*cosf(th);
 f x=ax+(p->tx-960-ax)*e,y=ay+(p->ty-372-ay)*e,z=az+(p->tz-az)*e;f an=.55f*(1-sm(u/1.80f));f c=cosf(an),s=sinf(an);f X=x*c+z*s,Z=-x*s+z*c,q=1500/(1500+(Z<-1100?-1100:Z));V3 v={960+X*q,372+y*q,Z,q};(void)k;return v;}
typedef struct{f x,y,vx,vy,b,l,p;int c;}Sp;static Sp S[9000];static int ns=0;
static void spark(f x,f y,f vx,f vy,f t,f l,f p){Sp*s=&S[ns++%9000];*s=(Sp){x,y,vx,vy,t,l,p,(int)(R()*3)};}
static f noise(f*T,f x,f y){int X=(int)floorf(x),Y=(int)floorf(y);f u=x-X,v=y-Y;u=u*u*(3-2*u);v=v*v*(3-2*v);
 #define N_(a,b) T[(((b)&63)<<6)|((a)&63)]
 return (N_(X,Y)*(1-u)+N_(X+1,Y)*u)*(1-v)+(N_(X,Y+1)*(1-u)+N_(X+1,Y+1)*u)*v;}
typedef struct{char n[8];int w,h,x,y;f r,g,b,t0,d,dy,a;uint8_t*m;}Tx;static Tx tx[16];static int ntx=0;
static void box(f*a,f*t,int w,int h,int r){ /* one box blur each way */
 for(int y=0;y<h;y++)for(int c=0;c<3;c++){f s=0;for(int x=-r;x<=r;x++)s+=a[3*(y*w+(int)cl(x,0,w-1))+c];for(int x=0;x<w;x++){t[3*(y*w+x)+c]=s/(2*r+1);int i=x+r+1,j=x-r;s+=a[3*(y*w+(i>w-1?w-1:i))+c]-a[3*(y*w+(j<0?0:j))+c];}}
 for(int c=0;c<3;c++)for(int x=0;x<w;x++){f s=0;for(int y=-r;y<=r;y++)s+=t[3*((int)cl(y,0,h-1)*w+x)+c];for(int y=0;y<h;y++){a[3*(y*w+x)+c]=s/(2*r+1);int i=y+r+1,j=y-r;s+=t[3*((i>h-1?h-1:i)*w+x)+c]-t[3*((j<0?0:j)*w+x)+c];}}}
int main(int ac,char**av){
 int f0=0,f1=(int)(END*FPS);int step=1;if(ac>2){f0=atoi(av[1]);f1=atoi(av[2]);}if(ac>3)step=atoi(av[3]);
 F=malloc(W*H*12);G=malloc(W*H*12);OUT=malloc(W*H*3);BG=malloc(W*H*8);VIG=malloc(W*H*4);NX=calloc(W*H,4);NY=calloc(W*H,4);NZ=calloc(W*H,4);EX=calloc(W*H,4);
 SIG=rd("sig.bin",W*H);MARK=rd("mark.bin",W*H);TV=rd("tv.bin",W*H);
 FILE*q=fopen("texts.txt","r");while(ntx<16&&fscanf(q,"%7s %d %d %d %d %f %f %f %f %f %f %f",tx[ntx].n,&tx[ntx].w,&tx[ntx].h,&tx[ntx].x,&tx[ntx].y,&tx[ntx].r,&tx[ntx].g,&tx[ntx].b,&tx[ntx].t0,&tx[ntx].d,&tx[ntx].dy,&tx[ntx].a)==12){char z[32];sprintf(z,"%s.bin",tx[ntx].n);tx[ntx].m=rd(z,(size_t)tx[ntx].w*tx[ntx].h);ntx++;}fclose(q);
 order();swoosh();relief();qsort(K,nk,sizeof(Ink),cmpi);fprintf(stderr,"ink %d, mark %d-%d x %d-%d, texts %d\n",nk,mx0,mx1,my0,my1,ntx);
 static f T1[4096],T2[4096];for(int i=0;i<4096;i++){T1[i]=R();T2[i]=R();}
 for(int y=0;y<H;y++)for(int x=0;x<W;x++){f u=(x-960)/960.f,v=(y-540)/540.f;BG[2*(y*W+x)]=expf(-(u*u*1.5f+(v+.32f)*(v+.32f)*2.3f));BG[2*(y*W+x)+1]=expf(-((u-.55f)*(u-.55f)*2.2f+(v-.35f)*(v-.35f)*1.6f));f r=u*u*.55f+v*v*.45f;VIG[y*W+x]=1-.52f*cl(r,0,1.4f);}
 /* the cloud: from the ink to the letters */
 int*ti=malloc(W*H*4),nt=0;for(int i=0;i<W*H;i++)if(MARK[i]>120)ti[nt++]=i;pt=malloc(sizeof(P)*NP);
 for(int i=0;i<NP;i++){P*p=pt+i;Ink*k;do k=K+(int)(R()*nk);while(k->a<R());int m=ti[(int)(R()*nt)];p->sx=k->x+R();p->sy=k->y+R();p->tx=m%W+R();p->ty=m/W+R();p->tz=(R()-.5f)*26;f a=R()*6.2832f;p->dx=R()<.5f?-1:1;p->dy=sinf(a);p->dz=R();p->rr=6+190*powf(R(),3.2f);p->ph=R()*1.3f;p->dl=.52f+.34f*fabsf(p->tx-960)/660.f+.16f*R();p->br=.55f+.9f*R()*R();p->tv=TV[m]>120;}
 typedef struct{f x,y,z,s,p,vx,vy;}D;D du[420];for(int i=0;i<420;i++)du[i]=(D){R()*W,R()*H,.3f+R(),.6f+1.9f*R()*R()*R(),R()*6.28f,(R()-.5f)*14,-4-R()*12};
 static f LUT[4097];for(int i=0;i<=4096;i++){f x=i/4096.f;x=x*x*10;f y=(x*(2.51f*x+.03f))/(x*(2.43f*x+.59f)+.14f);LUT[i]=255*powf(cl(y,0,1),1/2.2f);}
 f tipx=-200,tipy=900,lx=-200,ly=900;Ink*first=K;f sx=first->x,sy=first->y;
 int qw=W/4,qh=H/4,ow=W/16,oh=H/16;f*B1=malloc(qw*qh*12),*B2=malloc(ow*oh*12),*TM=malloc(qw*qh*12),*RY=malloc(qw*qh*12),*fog=malloc((W/8+2)*(H/8+2)*4);
 for(int fr=0;fr<f1;fr++){f t=fr/FPS,dt=1/FPS;int draw=fr>=f0&&((fr-f0)%step==0);
  /* ---- the tip of the light */
  lx=tipx;ly=tipy;int act=0;f pw=0;
  if(0){f u=(t-.30f)/(W0-.30f),e=u*u*(3-2*u);tipx=-160+(sx+160)*e;tipy=980+(sy-980)*e-210*sinf(3.14159f*e);act=1;pw=.5f+.5f*u;}
  else if(0){f bx=0,by=0,n=0,cx=0,cy=0,m=0;for(int i=0;i<nk;i++){if(K[i].t>t)break;if(K[i].t>t-dt*.55f){bx+=K[i].x;by+=K[i].y;n++;if(hypotf(K[i].x-tipx,K[i].y-tipy)<120){cx+=K[i].x;cy+=K[i].y;m++;}}}if(m>0){tipx=cx/m;tipy=cy/m;}else if(n>0){tipx=bx/n;tipy=by/n;}act=1;pw=1;if(t>SW1-.12f)pw=cl((SW1-t)/.12f,0,1);}
  if(act&&fr){f vx=(tipx-lx)*FPS,vy=(tipy-ly)*FPS;f sp=hypotf(vx,vy);if(sp>2600){vx*=2600/sp;vy*=2600/sp;}int n=t<W0?14:34;for(int i=0;i<n;i++){f a=R(),g=R()*6.2832f,s=40+300*R()*R();spark(lx+(tipx-lx)*a,ly+(tipy-ly)*a,vx*.10f+cosf(g)*s,vy*.10f+sinf(g)*s-60,t-dt*(1-a),.35f+.85f*R(),.5f+1.4f*R());}}
  if(fr==(int)(TI*FPS)+1)for(int i=0;i<2200;i++){int m=ti[(int)(R()*nt)];f g=R()*6.2832f,s=60+620*R()*R();spark(m%W,m/W,cosf(g)*s*1.5f,sinf(g)*s-120,t,.4f+1.3f*R(),.5f+1.5f*R());}
  if(t>TB+.05f&&t<TB+1.2f){f g=sm((t-TB)/.35f)*(1-sm((t-TB-.80f)/.42f));for(int h=0;h<2;h++)for(int i=0;i<16;i++){P z={0};z.dx=h?1:-1;z.dz=h?.02f:.98f;z.ph=.6f;z.dl=9;z.tx=960;z.ty=372;f q=R();V3 v=where(&z,t-dt*q);f a=R()*6.2832f,w=12+190*R()*R();spark(v.x,v.y,cosf(a)*w,sinf(a)*w,t-dt*q,.3f+.7f*R(),(.35f+.9f*R())*g);}}
  for(int i=0;i<9000;i++){Sp*s=S+i;if(s->l<=0||t-s->b>s->l)continue;f k=1-1.7f*dt;s->vx*=k;s->vy=s->vy*k+330*dt;s->x+=s->vx*dt;s->y+=s->vy*dt;}
  if(!draw)continue;
  /* ---- the dark, with slow smoke in two lights */
  f up=sm(t/.9f),im=t>TI?expf(-(t-TI)*2.0f):0,br=.86f+.14f*sinf(t*1.5f);
  for(int y=0;y<=H/8;y++)for(int x=0;x<=W/8;x++){f a=noise(T1,x*.045f+t*.10f,y*.07f-t*.05f)*.6f+noise(T2,x*.11f-t*.16f,y*.15f+t*.07f)*.4f;fog[y*(W/8+2)+x]=.35f+1.25f*a*a*1.35f;}
  f g1=(.40f+.60f*sm((t-TB)/1.6f))*br*up+.9f*im,g2=.8f*up;
  for(int y=0;y<H;y++){int Y=y>>3;f v=(y&7)/8.f;f*a=fog+Y*(W/8+2),*b=a+(W/8+2);for(int x=0;x<W;x++){int X=x>>3;f u=(x&7)/8.f;f n=(a[X]*(1-u)+a[X+1]*u)*(1-v)+(b[X]*(1-u)+b[X+1]*u)*v;f p=BG[2*(y*W+x)]*g1*n,o=BG[2*(y*W+x)+1]*g2*n;f*z=F+3*(y*W+x);z[0]=.0012f+p*.0035f+o*.0045f;z[1]=.0018f+p*.046f+o*.013f;z[2]=.0032f+p*.033f+o*.046f;}}
  for(int i=0;i<420;i++){D*d=du+i;f x=fmodf(d->x+d->vx*t*d->z+W*4,W),y=fmodf(d->y+d->vy*t*d->z+H*4,H),b=(.10f+.10f*sinf(t*2.2f+d->p))*up*(1+2*im);if(d->s<1.05f)spl(x,y,b*1.6f,b*2.4f,b*2.2f);else blob(x,y,d->s,b*.35f,b*.62f,b*.55f);}
  /* ---- the name being written, and glowing */
  if(0){f go=t<TB?1:cl(1-(t-TB)/.13f,0,1),sw=(t-(SW1-.05f))/.42f,ri=sm((t-(TB-.26f))/.26f);for(int i=0;i<nk;i++){Ink*k=K+i;if(k->t>t)break;f ag=t-k->t,h=expf(-ag/.13f)*3.0f,c=expf(-ag/.55f),w=expf(-powf((k->x+(k->y-560)*.5f)/1920.f-(sw*1.5f-.25f),2)/.0045f)*1.6f*(sw>0&&sw<1);f b=k->a*go*(1+1.3f*ri);add(k->x,k->y,b*(.62f+h+.22f*c+w),b*(.86f+h*1.02f+.12f*c+w),b*(.80f+h+.12f*c+w));}}
  if(act)flare(tipx,tipy,pw*(t<W0?.75f:1)*(.9f+.2f*R()));
  /* ---- the cloud */
  if(t>=TB){f go=t<TI?1:cl(1-(t-TI)/.34f,0,1);if(go>0)for(int i=0;i<NP;i++){P*p=pt+i;V3 a=where(p,t-.016f),b=where(p,t);if(t>TI){f d=(t-TI)*90;b.x+=p->dx*d;b.y+=p->dy*d;a.x+=p->dx*d*.7f;a.y+=p->dy*d*.7f;}f e=sm5((t-TB-p->dl)/.86f),l=p->br*go*b.a*b.a*(.40f+.22f*sinf(p->ph*30+t*17))*(1-.30f*e)*sm((t-TB-.35f*fabsf(p->dz-.5f)*2+.35f)/.55f)*(.95f+.05f*e);f r=(p->dx>0?.16f:.30f)*(1-e)+(p->tv?.08f:.85f)*e,g=(p->dx>0?.98f:.62f)*(1-e)+.95f*e,bl=(p->dx>0?.66f:1.12f)*(1-e)+(p->tv?.54f:.98f)*e;streak(a.x,a.y,b.x,b.y,l*r,l*g,l*bl);}}
  if(t>TB&&t<TB+1.25f){f u=t-TB,g=sm(u/.35f)*(1-sm((u-.80f)/.42f));for(int h=0;h<2;h++){P z={0};z.dx=h?1:-1;z.dy=0;z.dz=h?.02f:.98f;z.rr=0;z.ph=.6f;z.dl=9;z.tx=960;z.ty=372;V3 v=where(&z,t);flare(v.x,v.y,g*.95f);}}
  for(int i=0;i<9000;i++){Sp*s=S+i;f a=t-s->b;if(s->l<=0||a<0||a>s->l)continue;f u=1-a/s->l,l=s->p*u*u*2.1f;f r=s->c==0?1:.35f+.6f*u*u,g=1,b=s->c==2?1.15f:.72f+.28f*u;streak(s->x-s->vx*.016f,s->y-s->vy*.016f,s->x,s->y,l*r,l*g,l*b);}
  /* ---- the letters in metal */
  f mt=sm((t-(TI-.09f))/.24f);if(mt>0){f hot=t>TI-.09f?expf(-(t-TI+.09f)*3.6f)*2.4f:0,sw=again(t-TI-.42f)/1.05f,lx_=-.4f+1.8f*sm(sw),hh=(my1-my0)*.5f,yc=(my0+my1)*.5f;
   for(int y=my0;y<my1+18;y++)for(int x=mx0;x<=mx1;x++){int i=y*W+x;f m=MARK[i]/255.f,ex=EX[i];if(m<=0&&ex<=0)continue;f*z=F+3*i;if(ex>0){f a=cl(ex*3,0,1)*mt,s=ex*.34f;z[0]=z[0]*(1-a)+a*s*.10f;z[1]=z[1]*(1-a)+a*s*.62f;z[2]=z[2]*(1-a)+a*s*.47f;}if(m<=0)continue;
    f nx=NX[i],ny=NY[i],nz=NZ[i],yy=(y-yc)/hh,s=2*nz*ny*.95f+yy*.60f-.04f+.05f*sinf(x*.006f+t*.9f),c,cr,cg,cb;
    f up=.26f+.66f*powf(cl(-s,0,2),.80f),lo=.020f+.46f*powf(cl(s-.02f,0,2),1.05f),hk=sm((s+.030f)/.060f);c=up*(1-hk)+lo*hk;cr=(.93f*(1-hk)+.50f*hk)*c;cg=(1.0f*(1-hk)+.98f*hk)*c;cb=(1.05f*(1-hk)+.90f*hk)*c;
    f rx=2*nz*nx,ba=(x-mx0)/(f)(mx1-mx0)+(y-yc)/900.f*1.2f+rx*.10f-lx_;f w=expf(-ba*ba/.0042f)*2.9f*(sw>0&&sw<1),rim=powf(1-nz,2.4f)*.50f;cr+=w+rim*.55f+hot;cg+=w+rim*.95f+hot;cb+=w+rim*.85f+hot;
    if(TV[i]>0){f v=TV[i]/255.f;cr=cr*(1-v)+v*(cr*.030f+w*.50f+hot*.45f);cg=cg*(1-v)+v*cg*.74f;cb=cb*(1-v)+v*(cb*.30f+w*.38f+hot*.28f);}
    f a=m*mt;z[0]=z[0]*(1-a)+a*cr;z[1]=z[1]*(1-a)+a*cg;z[2]=z[2]*(1-a)+a*cb;}
   /* the glint on the dot when the light has passed */
   f gl=again(t-TI-1.28f);if(gl>0&&gl<.75f){f p=sinf(3.14159f*gl/.75f);flare(1215,424,p*p*.62f);}
   /* the floor under them */
   int y0=my1+22;for(int y=y0;y<y0+170;y++){int s=2*y0-y-8;if(s<my0)break;f k=.34f*mt*expf(-(y-y0)/40.f)*powf(1-(y-y0)/170.f,1.6f);f wv=2.2f*sinf(y*.42f+t*3.1f)+(y-y0)*.02f*sinf(y*.9f-t*5);int q=1+(y-y0)/26;for(int x=q+8;x<W-q-8;x++){int X=x+(int)wv;f*a=F+3*(s*W+X-q),*b=F+3*(s*W+X),*c=F+3*(s*W+X+q),*z=F+3*(y*W+x);z[0]+=k*(a[0]+b[0]+c[0])*.28f;z[1]+=k*(a[1]+b[1]+c[1])*.33f;z[2]+=k*(a[2]+b[2]+c[2])*.33f;}}}
  /* ---- the blow when the letters lock */
  if(t>=TI&&t<TI+1.3f){f u=t-TI,Rr=1650*(1-expf(-u*2.5f)),th=16+70*u,a=.75f*expf(-u*3.4f),fl=expf(-u/.06f)*.12f;for(int y=0;y<H;y++){f dy=(y-486)/.20f;for(int x=0;x<W;x++){f dx=x-960,d=(sqrtf(dx*dx+dy*dy)-Rr)/th;f e=fl;if(d>-3&&d<3)e+=a*expf(-d*d);if(e>.002f){f*z=F+3*(y*W+x);z[0]+=e*.45f;z[1]+=e;z[2]+=e*.88f;}}}}
  /* ---- the words */
  for(int k=0;k<ntx;k++){Tx*x=tx+k;if(!strcmp(x->n,"cre")){f u=(t-x->t0)/x->d;if(u<=0)continue;f e=u>=1?1:u*u*(3-2*u)*.55f+u*.45f,fx=-40+e*(x->w+120);
   for(int j=0;j<x->h;j++){int Y=x->y+j;if(Y<0||Y>=H)continue;for(int i=0;i<x->w;i++){int m=x->m[j*x->w+i];if(!m)continue;f q=cl((fx-i)/46.f,0,1);q=q*q*(3-2*q);f v=m/255.f*q;if(v<=0)continue;f hot=1+1.5f*expf(-(fx-i)*(fx-i)/2600.f)*(u<1);f*z=F+3*(Y*W+x->x+i);z[0]=z[0]*(1-v)+v*x->r*hot;z[1]=z[1]*(1-v)+v*x->g*hot;z[2]=z[2]*(1-v)+v*x->b*hot;}}
   if(u<1){static f py=0;f n=0,y=0;for(int i=(int)fx-14;i<=(int)fx+14;i++)if(i>=0&&i<x->w)for(int j=0;j<x->h;j++){int m=x->m[j*x->w+i];n+=m;y+=m*j;}if(n>0){f c=y/n;py=py==0?c:py+(c-py)*.45f;}if(fx>0&&fx<x->w)flare(x->x+fx,x->y+py,.16f*sm(u/.08f)*(1-sm((u-.90f)/.10f)));}
   continue;}
   f a=eo((t-x->t0)/x->d)*x->a;if(a<=0)continue;f off=x->dy*(1-eo((t-x->t0)/x->d));int oy=(int)floorf(off);f fr_=off-oy;for(int j=-1;j<=x->h;j++){int Y=x->y+j+oy;if(Y<0||Y>=H)continue;for(int i=0;i<x->w;i++){f v=((j>=0&&j<x->h?x->m[j*x->w+i]:0)*(1-fr_)+(j-1>=0&&j-1<x->h?x->m[(j-1)*x->w+i]:0)*fr_)/255.f*a;if(v<=0)continue;int X=x->x+i;if(X<0||X>=W)continue;f*z=F+3*(Y*W+X);z[0]=z[0]*(1-v)+v*x->r;z[1]=z[1]*(1-v)+v*x->g;z[2]=z[2]*(1-v)+v*x->b;}}}
  /* ---- light through the letters, and the glow */
  for(int y=0;y<qh;y++)for(int x=0;x<qw;x++){f r=0,g=0,b=0;for(int j=0;j<4;j++){f*z=F+3*((y*4+j)*W+x*4);for(int i=0;i<4;i++){r+=z[3*i];g+=z[3*i+1];b+=z[3*i+2];}}r/=16;g/=16;b/=16;f l=(r+g+b)/3,k=l>.42f?(l-.42f)/l:0;f*o=B1+3*(y*qw+x);o[0]=r*k;o[1]=g*k;o[2]=b*k;}
  f rs=.16f*sm((t-TB)/.6f)*(1-sm((t-TI+.2f)/.2f))+(t>TI-.05f?1.05f*expf(-(t-TI+.05f)*1.25f)+.20f:0);
  if(rs>.001f){f LX=(760+240*(t-TI)*.55f)/4,LY=330/4.f;if(t<TI){LX=240;LY=93;}int n=30;for(int y=0;y<qh;y++)for(int x=0;x<qw;x++){f r=0,g=0,b=0,w=1,X=x,Y=y,dx=(LX-x)*.86f/n,dy=(LY-y)*.86f/n;f jt=((x*7+y*13)&7)/8.f;X+=dx*jt;Y+=dy*jt;for(int i=0;i<n;i++){int a=(int)X,c=(int)Y;if((unsigned)a<(unsigned)qw&&(unsigned)c<(unsigned)(125)){f*z=B1+3*(c*qw+a);r+=z[0]*w;g+=z[1]*w;b+=z[2]*w;}X+=dx;Y+=dy;w*=.955f;}f*o=RY+3*(y*qw+x);o[0]=r*rs*.020f;o[1]=g*rs*.036f;o[2]=b*rs*.032f;}box(RY,TM,qw,qh,2);}
  for(int y=0;y<oh;y++)for(int x=0;x<ow;x++){f r=0,g=0,b=0;for(int j=0;j<4;j++)for(int i=0;i<4;i++){int Y=y*4+j;if(Y>=qh)Y=qh-1;f*z=B1+3*(Y*qw+x*4+i);r+=z[0];g+=z[1];b+=z[2];}f*o=B2+3*(y*ow+x);o[0]=r/16;o[1]=g/16;o[2]=b/16;}
  box(B1,TM,qw,qh,2);box(B1,TM,qw,qh,2);box(B1,TM,qw,qh,3);box(B2,TM,ow,oh,2);box(B2,TM,ow,oh,3);box(B2,TM,ow,oh,4);
  for(int y=0;y<H;y++){f fy=cl((y-1.5f)/4.f,0,qh-1.001f);int Y=(int)fy;f v=fy-Y;f gy=cl((y-7.5f)/16.f,0,oh-1.001f);int Z=(int)gy;f w=gy-Z;for(int x=0;x<W;x++){f fx=cl((x-1.5f)/4.f,0,qw-1.001f);int X=(int)fx;f u=fx-X;f gx=cl((x-7.5f)/16.f,0,ow-1.001f);int Q=(int)gx;f o=gx-Q;f*a=B1+3*(Y*qw+X),*b=B2+3*(Z*ow+Q),*c=RY+3*(Y*qw+X),*z=F+3*(y*W+x);
    for(int k=0;k<3;k++){z[k]+=.50f*((a[k]*(1-u)+a[k+3]*u)*(1-v)+(a[k+3*qw]*(1-u)+a[k+3+3*qw]*u)*v)+.62f*((b[k]*(1-o)+b[k+3]*o)*(1-w)+(b[k+3*ow]*(1-o)+b[k+3+3*ow]*o)*w);if(rs>.001f)z[k]+=(c[k]*(1-u)+c[k+3]*u)*(1-v)+(c[k+3*qw]*(1-u)+c[k+3+3*qw]*u)*v;}}}
  /* ---- the camera: a slow push, a knock when the letters lock */
  f zo=1.05f-.05f*sm(t/TI)+.022f*sm((t-TI)/3.6f)+(t>TI?.022f*expf(-(t-TI)*4.5f):0),shx=0,shy=0,ca=.0004f;if(t>TI){f e=expf(-(t-TI)*7);shx=9*e*sinf((t-TI)*71);shy=7*e*cosf((t-TI)*83);ca+=.0060f*expf(-(t-TI)*5);}if(t<.0f)zo=1;
  for(int y=0;y<H;y++)for(int x=0;x<W;x++){uint8_t*o=OUT+3*(y*W+x);f vg=VIG[y*W+x];for(int k=0;k<3;k++){f z=1/(zo*(k==0?1+ca:k==2?1-ca:1));f X=cl(960+(x-960)*z+shx,0,W-1.001f),Y=cl(540+(y-540)*z+shy,0,H-1.001f);int a=(int)X,b=(int)Y;f u=X-a,v=Y-b;f*p=F+3*(b*W+a)+k;f c=(p[0]*(1-u)+p[3]*u)*(1-v)+(p[3*W]*(1-u)+p[3*W+3]*u)*v;c*=vg;f i=sqrtf(cl(c,0,9.99f)*.1f)*4096;int I=(int)i;f d=LUT[I]+(LUT[I<4096?I+1:I]-LUT[I])*(i-I);sd^=sd<<13;sd^=sd>>17;sd^=sd<<5;d+=((sd&1023)/1023.f-.5f)*2.3f;o[k]=(uint8_t)cl(d+.5f,0,255);}}
  fwrite(OUT,1,W*H*3,stdout);
 }
 return 0;}
