"""Builds the Shonti launch animation (Lottie), splash icons and wordmarks. Usage: gen.py OUT_DIR
Needs next to it: cat.png (1024 cut-out logo), fredoka.ttf (OFL), ref/<theme>.webp (colour references)."""
import base64, io, json, os, sys
import numpy as np
from PIL import Image, ImageDraw
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont
from fontTools.pens.recordingPen import DecomposingRecordingPen
from fontTools.pens.boundsPen import BoundsPen
H=os.path.dirname(os.path.abspath(__file__)); OUT=sys.argv[1]; os.makedirs(OUT,exist_ok=True)
cat=Image.open(H+'/cat.png').convert('RGBA'); cat=cat.crop(cat.getchannel('A').getbbox())
S=cat.width                                  # logo box is S wide (819x811)
# --- tail: polygon in 1024-icon pixels, relative to the crop origin (102,106)
TAIL=[(x*1024/740-102,y*1024/740-106) for x,y in [(60,225),(150,225),(195,290),(165,375),(122,455),(125,490),(150,512),(186,514),(196,528),(192,550),(60,550)]]
PIVOT=(188*1024/740-102,528*1024/740-106)
def split(im):
    a=np.asarray(im).copy(); m=Image.new('L',im.size,0); ImageDraw.Draw(m).polygon(TAIL,fill=255); m=np.asarray(m)>0
    lum=a[...,:3].astype(int); c0=np.asarray(cat)[...,:3].astype(int)
    dark=(c0.sum(2)<330)                     # tail stroke is much darker than the frame bar beside it
    from scipy import ndimage as nd
    lab,n=nd.label(m&dark&(np.asarray(cat)[...,3]>100)); big=np.argmax(np.bincount(lab.ravel())[1:])+1
    t=nd.binary_dilation(lab==big,iterations=5)&m
    tail=a.copy(); tail[~t,3]=0
    body=a.copy(); keep=np.zeros_like(t); yy,xx=np.indices(t.shape); keep=((xx-PIVOT[0])**2+(yy-PIVOT[1])**2)<20**2
    body[t&~keep,3]=0
    return Image.fromarray(body),Image.fromarray(tail)
def tint(im,ref):
    r=np.asarray(Image.open(ref).convert('RGBA')).reshape(-1,4); r=r[r[:,3]>250][:,:3].astype(float)
    r=r[(r.min(1)<235)]; w=np.array([.3,.59,.11]); r=r[np.argsort(r@w)]
    ramp=np.array([r[int(q*(len(r)-1))-200 if q==1 else int(q*(len(r)-1))] for q in np.linspace(0,1,9)])
    ramp=np.vstack([ramp[0]*.38,ramp]); ramp[-1]=ramp[-1]*.6+255*.4
    a=np.asarray(im).astype(np.uint8).copy(); l=a[...,:3]@w; op=l[a[...,3]>200]; lo,hi=np.percentile(op,1),np.percentile(op,99)
    x=np.clip((l-lo)/(hi-lo),0,1)*(len(ramp)-1)
    for c in range(3): a[...,c]=np.interp(x,range(len(ramp)),ramp[:,c]).round()
    return Image.fromarray(a)
# --- letters
font=instantiateVariableFont(TTFont(H+'/fredoka.ttf'),{'wght':600,'wdth':100}); gs=font.getGlyphSet(); cm=font.getBestCmap()
def glyphs(word):
    x=0; out=[]
    for ch in word:
        g=cm[ord(ch)]; b=BoundsPen(gs); gs[g].draw(b); p=DecomposingRecordingPen(gs); gs[g].draw(p); out.append((ch,x,b.bounds,p.value)); x+=gs[g].width
    return out
G=glyphs('Shonti'); X0=G[0][1]+G[0][2][0]; X1=G[-1][1]+G[-1][2][2]; CAP=G[0][2][3]
def contours(ops,fx,fy):
    """TrueType/quadratic outlines to Lottie cubic paths."""
    res=[];v=[];i=[];o=[]
    def close():
        if not v: return
        if len(v)>1 and abs(v[0][0]-v[-1][0])+abs(v[0][1]-v[-1][1])<.01: i[0]=i[-1]; [q.pop() for q in (v,i,o)]
        res.append({'i':[list(map(lambda n:round(n,2),q)) for q in i],'o':[list(map(lambda n:round(n,2),q)) for q in o],'v':[list(map(lambda n:round(n,2),q)) for q in v],'c':True})
    def cub(c1,c2,p):
        o[-1]=[c1[0]-v[-1][0],c1[1]-v[-1][1]]; v.append(p); i.append([c2[0]-p[0],c2[1]-p[1]]); o.append([0,0])
    for op,args in ops:
        pts=[(fx(a[0]),fy(a[1])) if a else None for a in args]
        if op=='moveTo': v,i,o=[pts[0]],[[0,0]],[[0,0]]
        elif op=='lineTo': v.append(pts[0]); i.append([0,0]); o.append([0,0])
        elif op=='qCurveTo':
            if pts[-1] is None: q=pts[:-1]; s=((q[-1][0]+q[0][0])/2,(q[-1][1]+q[0][1])/2); v,i,o=[s],[[0,0]],[[0,0]]; pts=q+[s]
            for k in range(len(pts)-1):
                c=pts[k]; e=pts[-1] if k==len(pts)-2 else ((c[0]+pts[k+1][0])/2,(c[1]+pts[k+1][1])/2); s=v[-1]
                cub((s[0]+2/3*(c[0]-s[0]),s[1]+2/3*(c[1]-s[1])),(e[0]+2/3*(c[0]-e[0]),e[1]+2/3*(c[1]-e[1])),e)
        elif op=='curveTo': cub(*pts)
        elif op in('closePath','endPath'): close()
    return res
# --- layout in composition units (1536 square), same span as the old wordmark (1085x344)
W0,SPAN=1536,1100; LOGO=350; GAP=48; START=1070.6   # START matches the static splash icon on TV and phone
TS=(SPAN-LOGO-GAP)/(X1-X0); LX=W0/2-SPAN/2; TX=LX+LOGO+GAP; BASE=768+CAP*TS/2
E1=dict(i={'x':.3,'y':1},o={'x':.5,'y':0}); E2=dict(i={'x':.25,'y':1},o={'x':.3,'y':0}); ES=dict(i={'x':.5,'y':1},o={'x':.5,'y':0})
def kf(*ks,e=ES):
    out=[]
    for n,k in enumerate(ks):
        t,s=k[0],k[1]; d={'t':t,'s':s if isinstance(s,list) else [s]}
        if n<len(ks)-1: d.update(k[2] if len(k)>2 else e)
        out.append(d)
    return {'a':1,'k':out}
def st(v): return {'a':0,'k':v}
PX=640
def bez(t,x1,x2):
    lo,hi=0,1
    for _ in range(40):
        m=(lo+hi)/2; lo,hi=(m,hi) if 3*m*(1-m)**2*x1+3*m*m*(1-m)*x2+m**3<t else (lo,m)
    return 3*lo*lo*(1-lo)+lo**3
def shrink(s0,s1):
    """The TV player also scales the whole picture 0.625 -> 1 over the first 42%, so the logo has to shrink
    faster than that from the first frame, or it visibly jumps up in size before it shrinks."""
    lin=dict(i={'x':.67,'y':.67},o={'x':.33,'y':.33}); out=[]
    for f in range(0,41,2):
        tv=.625+.375*bez(min(1,f/72/.42),.42,.58); e=bez(f/36 if f<36 else 1,.42,.42)
        seen=(s0*.625)*(1-e)+s1*.96*e
        out.append((f,[round(seen/tv,2)]*2+[100],lin))
    return out+[(48,[s1,s1,100])]
def b64(im,q=92):
    f=io.BytesIO(); im.save(f,'WEBP',quality=q,method=6,alpha_quality=95); return 'data:image/webp;base64,'+base64.b64encode(f.getvalue()).decode()
def lottie(im):
    body,tail=split(im); h=round(PX*cat.height/S); k=PX/S
    body=body.resize((PX,h),3); tail=tail.resize((PX,h),3); tb=(0,0)+tail.getchannel('A').getbbox()[2:]; tail=tail.crop(tb)
    s0=START/PX*100; s1=LOGO/PX*100; cx1=LX+LOGO/2
    layers=[]; n=20
    for gi,(ch,x,b,ops) in reversed(list(enumerate(G))):
        gx=TX+(x+(b[0]+b[2])/2-X0)*TS; gy=768
        fx=lambda u,x=x:TX+(x+u-X0)*TS-gx; fy=lambda u:BASE-u*TS-gy
        t=27+gi*4
        layers.append({'ddd':0,'ind':n,'ty':4,'nm':ch,'sr':1,'ip':0,'op':72,'st':0,'bm':0,'ao':0,'ks':{'a':st([0,0,0]),'o':kf((0,0),(t,0),(t+5,100)),'r':st(0),
          'p':kf((0,[gx-55,gy,0]),(t,[gx-55,gy,0],E2),(min(t+20,71),[gx,gy,0])),'s':kf((0,[45,45,100]),(t,[45,45,100],E2),(t+13,[107,107,100]),(min(t+22,71),[100,100,100]))},
          'shapes':[{'ty':'gr','nm':ch,'it':[*({'ty':'sh','nm':ch,'ks':st(c)} for c in contours(ops,fx,fy)),{'ty':'fl','nm':'White','c':st([1,1,1,1]),'o':st(100),'r':1},{'ty':'tr','a':st([0,0]),'p':st([0,0]),'s':st([100,100]),'r':st(0),'o':st(100)}]}]}); n-=1
    piv=[PIVOT[0]*k,PIVOT[1]*k,0]
    img=lambda ind,nm,ref,ks,**kw:{'ddd':0,'ind':ind,'ty':2,'nm':nm,'refId':ref,'sr':1,'ip':0,'op':72,'st':0,'bm':0,'ao':0,'ks':ks,**kw}
    layers.append(img(3,'Cat','cat',{'a':st([0,0,0]),'o':st(100),'r':st(0),'p':st([0,0,0]),'s':st([100,100,100])},parent=1))
    layers.append(img(2,'Tail','tail',{'a':st(piv),'o':st(100),'p':st(piv),'s':st([100,100,100]),'r':kf((0,0),(10,-5),(22,7),(36,-5),(50,3),(64,0))},parent=1))
    layers.append({'ddd':0,'ind':1,'ty':3,'nm':'Logo','sr':1,'ip':0,'op':72,'st':0,'bm':0,'ao':0,'ks':{'a':st([PX/2,h/2,0]),'o':st(100),'r':kf((0,0),(10,3),(30,-4),(44,0)),
       'p':kf((0,[768,768,0]),(10,[768,768,0],E1),(38,[cx1,768,0])),'s':kf(*shrink(s0,s1))}})
    return {'v':'5.12.2','fr':60,'ip':0,'op':72,'w':W0,'h':W0,'nm':'Shonti splash','ddd':0,'assets':[
        {'id':'cat','w':PX,'h':h,'u':'','p':b64(body),'e':1},{'id':'tail','w':tail.width,'h':tail.height,'u':'','p':b64(tail),'e':1}],'layers':layers}
def icon(im,size=770,box=410):
    k=size/770; w=round(box*k); r=im.resize((w,round(w*im.height/im.width)),3); c=Image.new('RGBA',(size,size)); c.alpha_composite(r,((size-r.width)//2,(size-r.height)//2)); return c
def wordmark(im):
    k=1085/SPAN*3; W,Hh=1085*3,344*3; c=Image.new('RGBA',(W,Hh),(255,255,255,0)); lw=round(LOGO*k*.985); r=im.resize((lw,round(lw*im.height/im.width)),3); c.alpha_composite(r,(0,(Hh-r.height)//2))
    return c,k
def wordmark_png(im):
    from PIL import ImageFont
    c,k=wordmark(im); f=ImageFont.truetype(H+'/fredoka.ttf',round(TS*k*font['head'].unitsPerEm)); f.set_variation_by_axes([600,100] if f.get_variation_axes()[0]['name'] in(b'Weight','Weight') else [100,600])
    d=ImageDraw.Draw(c); d.text((c.width-X1*TS*k,c.height/2+CAP*TS*k/2),'Shonti',font=f,fill='white',anchor='ls'); return c.resize((1085,344),3)
if __name__=='__main__':
    for key in ['','gold','arctic_blue','emerald','rose_gold','copper','graphite']:
        im=cat if not key else tint(cat,f'{H}/ref/{key}.webp'); sfx='_'+key if key else ''
        json.dump(lottie(im),open(f'{OUT}/splash{sfx}.json','w'),separators=(',',':'))
        ic=icon(im); ic.save(f'{OUT}/ic_splash_logo{sfx}.webp',quality=92,method=6); wordmark_png(im).save(f'{OUT}/app_logo_wordmark{sfx}.png')
        if not key:
            ic.crop((91,91,679,679)).save(f'{OUT}/launch_symbol.png')
            for n in (1,2,3): icon(im,288*n).crop((34*n,34*n,254*n,254*n)).save(f'{OUT}/LaunchSymbol@{n}x.png')
