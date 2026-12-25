"""export/features.json (выгрузка из preview.html) -> export/map.svg: по одному вектору на слой, для Figma.
Тема по имени из tokens.json: python to_svg.py day -> export/map-day.svg, без имени ночная."""
import json, os, sys
D=os.path.dirname(os.path.abspath(__file__)); p=lambda *a: os.path.join(D,*a)
F=json.load(open(p("export","features.json"),encoding="utf-8")); W,H=1700,1183; THEME=(sys.argv+["night"])[1]; T=json.load(open(p("tokens.json"),encoding="utf-8"))[THEME]
def clip(r):                                              # многоугольник по рамке
    for ax,lim,sg in ((0,0,1),(0,W,-1),(1,0,1),(1,H,-1)):
        o=[]; n=len(r)
        for i in range(n):
            a,b=r[i-1],r[i]; ia,ib=(a[ax]-lim)*sg>=0,(b[ax]-lim)*sg>=0
            if ia!=ib:
                t=(lim-a[ax])/(b[ax]-a[ax]); o.append([a[0]+t*(b[0]-a[0]),a[1]+t*(b[1]-a[1])])
            if ib: o.append(b)
        r=o
        if not r: break
    return r
def seg(a,b,box=(0,0,W,H)):                               # отрезок по рамке
    t0,t1=0,1; d=(b[0]-a[0],b[1]-a[1])
    for q,r in ((-d[0],a[0]-box[0]),(d[0],box[2]-a[0]),(-d[1],a[1]-box[1]),(d[1],box[3]-a[1])):
        if q==0:
            if r<0: return None
        else:
            t=r/q
            if q<0: t0=max(t0,t)
            else: t1=min(t1,t)
    if t0>t1: return None
    return [a[0]+t0*d[0],a[1]+t0*d[1]],[a[0]+t1*d[0],a[1]+t1*d[1]]
def simp(l,e=.35):
    if len(l)<3: return l
    a,b=l[0],l[-1]; dx,dy=b[0]-a[0],b[1]-a[1]; L=(dx*dx+dy*dy)**.5
    ds=[abs(dx*(a[1]-q[1])-dy*(a[0]-q[0]))/L if L else ((q[0]-a[0])**2+(q[1]-a[1])**2)**.5 for q in l[1:-1]]; m=max(ds)
    if m<=e: return [a,b]
    i=ds.index(m)+1; return simp(l[:i+1],e)[:-1]+simp(l[i:],e)
area=lambda r: sum(r[i-1][0]*r[i][1]-r[i][0]*r[i-1][1] for i in range(len(r)))/2
f1=lambda v: f"{v:.1f}".rstrip("0").rstrip(".")
dd=lambda pts,z: "M"+"L".join(f1(x)+" "+f1(y) for x,y in pts)+("Z" if z else "")
def rings(ids):
    out=[]
    for f in F[ids]:
        for poly in ([f["c"]] if f["t"]=="Polygon" else f["c"] if f["t"]=="MultiPolygon" else []):
            for i,r in enumerate(poly):
                r=clip(r[:-1] if r[0]==r[-1] else r)
                if len(r)<3 or abs(area(r))<2: continue
                if (area(r)>0)!=(i==0): r=r[::-1]         # внешние кольца в одну сторону, дыры в другую
                k=len(r)//2; r=simp(r[:k+1])[:-1]+simp(r[k:]+[r[0]])[:-1]; out.append(r)
    return out
TX,TY,TS=902,331,1024                                     # угол тайла и его размер на экране: у горизонталей обрезаем запас по краям
def tile(l):
    x,y=l[len(l)//2]; i,j=(x-TX)//TS,(y-TY)//TS; return max(0,TX+i*TS),max(0,TY+j*TS),min(W,TX+(i+1)*TS),min(H,TY+(j+1)*TS)
def lines(ids,ok=lambda q:True):
    out=[]
    for f in F[ids]:
        if not ok(f["p"]): continue
        for l in ([f["c"]] if f["t"]=="LineString" else f["c"] if f["t"]=="MultiLineString" else []):
            cur=[]; box=tile(l) if ids=="contour" else (0,0,W,H)
            for a,b in zip(l,l[1:]):
                s=seg(a,b,box)
                if not s: 
                    if len(cur)>1: out.append(cur)
                    cur=[]; continue
                if not cur or cur[-1]!=s[0]:
                    if len(cur)>1: out.append(cur)
                    cur=[s[0]]
                cur.append(s[1])
            if len(cur)>1: out.append(cur)
    return [simp(l) for l in out]
def wind(x,y,rs):
    w=0
    for r in rs:
        for i in range(len(r)):
            (x0,y0),(x1,y1)=r[i-1],r[i]
            if (y0<=y)!=(y1<=y):
                xx=x0+(y-y0)*(x1-x0)/(y1-y0)
                if xx>x: w+=1 if y1>y0 else -1
    return w!=0
R={k:rings(k) for k in ("scrub","forest","swamp","water","building")}; out=[]; cnt={}
def fill(name,k,color,op=1):
    if R[k]: cnt[name]=sum(map(len,R[k])); out.append(f'<path id="{name}" d="{"".join(dd(r,1) for r in R[k])}" fill="{T[color]}" fill-opacity="{op}"/>')
def line(name,ls,color,w,op=1,extra='stroke-linecap="round"'):
    if ls: cnt[name]=sum(map(len,ls)); out.append(f'<path id="{name}" d="{"".join(dd(l,0) for l in ls)}" stroke="{T[color]}" stroke-width="{w}" stroke-opacity="{op}" stroke-linejoin="round" {extra}/>')
fill("Редколесье","scrub","scrub"); fill("Лес","forest","forest")
S=512; dots=[]
for x,y,r in json.load(open(p("dist","trees.json"))):
    for i in range(W//S+1):
        for j in range(H//S+1):
            X,Y=x+i*S,y+j*S
            if r+1<X<W-r-1 and r+1<Y<H-r-1 and wind(X,Y,R["forest"]) and not wind(X,Y,R["swamp"]) and not wind(X,Y,R["water"]): dots.append((X,Y,r))
cnt["Деревья, шт."]=len(dots)
out.append(f'<path id="Деревья" fill="{T["tree"]}" d="'+"".join(f"M{f1(x-r)} {f1(y)}a{r} {r} 0 1 0 {2*r} 0a{r} {r} 0 1 0 {-2*r} 0Z" for x,y,r in dots)+'"/>')
fill("Болото","swamp","swamp",.6)
line("Горизонтали",lines("contour",lambda q:q.get("level")!=1),"contour",.7,.45); line("Горизонтали толстые",lines("contour",lambda q:q.get("level")==1),"contour",1.4,.45)
fill("Вода","water","water"); line("Ручьи",lines("stream"),"water",2.5); fill("Постройки","building","built")
line("Тропы",lines("path"),"road",1.6,1,'stroke-dasharray="4.8 2.4"'); line("Дороги",lines("track"),"road",4); line("Шоссе",lines("road"),"road",8)
svg=f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" viewBox="0 0 {W} {H}" fill="none"><rect id="Открытое" width="{W}" height="{H}" fill="{T["open"]}"/>'+"".join(out)+"</svg>"
open(p("export","map.svg" if THEME=="night" else f"map-{THEME}.svg"),"w",encoding="utf-8").write(svg); print(cnt,len(svg)//1024,"КБ")
