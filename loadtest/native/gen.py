"""公式サーバー 1.20.1 の地形設定(JSON)から、CPU用(C++)とGPU用(GLSL)の計算コードと表を作る。
使い方: gen.py <data/minecraft/worldgen のフォルダ> <出力先>"""
import json,hashlib,struct,sys,os
B=sys.argv[1]+'/';O=sys.argv[2]+'/';S=os.path.dirname(os.path.abspath(__file__))+'/'
M64=(1<<64)-1
def load(kind,name): return json.load(open(B+kind+'/'+name.split(':')[-1]+'.json'))
# ---- xoroshiro ----
def mix(z):
    z=((z^(z>>30))*0xBF58476D1CE4E5B9)&M64; z=((z^(z>>27))*0x94D049BB133111EB)&M64; return z^(z>>31)
rotl=lambda x,k:((x<<k)|(x>>(64-k)))&M64
class X:
    def __init__(s,lo,hi): s.lo,s.hi=(lo,hi) if lo|hi else (0x9E3779B97F4A7C15,0x6A09E667F3BCC909)
    def nl(s):
        l,m=s.lo,s.hi; n=(rotl((l+m)&M64,17)+l)&M64; m^=l
        s.lo=rotl(l,49)^m^((m<<21)&M64); s.hi=rotl(m,28); return n
    def nd(s): return (s.nl()>>11)*1.1102230246251565E-16
    def ni(s,b):
        l=s.nl()&0xffffffff; m=l*b; k=m&0xffffffff
        if k<b:
            j=((1<<32)-b)%b
            while k<j: l=s.nl()&0xffffffff; m=l*b; k=m&0xffffffff
        return m>>32
    def fork(s): a=s.nl(); return Pos(a,s.nl())
class Pos:
    def __init__(s,lo,hi): s.lo,s.hi=lo,hi
    def h(s,name):
        a,b=struct.unpack('>QQ',hashlib.md5(name.encode()).digest()); return X(a^s.lo,b^s.hi)
SEED=42
lo=(SEED&M64)^0x6A09E667F3BCC909
root=X(mix(lo),mix((lo+0x9E3779B97F4A7C15)&M64)).fork()
perms=[]  # (xo,yo,zo,bytes)
def improved(r):
    o=[r.nd()*256 for _ in range(3)]; p=list(range(256))
    for i in range(256):
        j=r.ni(256-i); p[i],p[i+j]=p[i+j],p[i]
    perms.append((*o,bytes(p))); return len(perms)-1
ncache={}
def noise(name):  # -> list of (perm, inputfactor, amp)
    if name in ncache: return ncache[name]
    d=load('noise',name); r=root.h('minecraft:'+name.split(':')[-1]); fo,am=d['firstOctave'],d['amplitudes']; out=[]
    nz=[i for i,a in enumerate(am) if a]; vf=0.16666666666666666/(0.1*(1+1/(nz[-1]-nz[0]+1)))
    n=len(am)
    for w in range(2):
        q=r.fork(); f=2.0**fo; v=2.0**(n-1)/(2.0**n-1)
        for i,a in enumerate(am):
            if a: out.append((improved(q.h('octave_%d'%(fo+i))),f*(1.0181268882175227 if w else 1),a*v*vf))
            f*=2; v/=2
    ncache[name]=out; return out
uses=[]; octs=[] # oct: perm, sx,sy,sz, amp, k, axis map (ax,ay,az index of world origin axis or -1), div
def use(name,sx,sy,sz,axes=(0,1,2),div=(1,1,1)):
    key=(name,sx,sy,sz,axes,div)
    for i,u in enumerate(uses):
        if u[0]==key: return i
    st=len(octs)
    for p,f,a in noise(name): octs.append((p,sx*f,sy*f,sz*f,a,f,axes,div))
    uses.append((key,st,len(octs)-st)); return len(uses)-1
def U(i): return '%d,%d'%(uses[i][1],uses[i][1]+uses[i][2])
F=lambda v:repr(float(v))
# ---- splines ----
spl={}; spsrc=[]
CO={'overworld/continents':'c','overworld/erosion':'e','overworld/ridges':'r','overworld/ridges_folded':'f'}
def spline(s):
    if not isinstance(s,dict): return F(s)
    k=json.dumps(s,sort_keys=True)
    if k in spl: return spl[k]
    x=CO[s['coordinate'].split(':')[1]]; P=s['points']; v=[spline(p['value']) for p in P]
    L=[p['location'] for p in P]; D=[p['derivative'] for p in P]; n=len(P)
    ext=lambda i: v[i] if D[i]==0 else '%s+%s*(%s-(%s))'%(v[i],F(D[i]),x,F(L[i]))
    b='if(%s<%s)return %s;'%(x,F(L[0]),ext(0))
    for i in range(n-1):
        b+='\n if(%s<%s)return hermite(%s,%s,%s,%s,%s,%s,%s);'%(x,F(L[i+1]),x,F(L[i]),F(L[i+1]),v[i],v[i+1],F(D[i]),F(D[i+1]))
    b+='\n return %s;'%ext(n-1)
    nm='sp%d'%len(spsrc); spsrc.append('real %s(real c,real e,real r,real f){%s}'%(nm,b)); spl[k]=nm+'(c,e,r,f)'; return spl[k]
# ---- expression codegen ----
nvt=[]
class G:
    def __init__(s,sub): s.sub=sub; s.n=0; s.out=[]; s.memo=[{}]; s.nv=[[]]; s.out.append('@0'); s.sc=0; s.st=[0]
    def t(s,e): s.n+=1; s.out.append('real t%d=%s;'%(s.n,e)); return 't%d'%s.n
    def look(s,k):
        for m in reversed(s.memo):
            if k in m: return m[k]
    def branch(s,cond,fa,fb):
        s.n+=1; r='t%d'%s.n; s.out.append('real %s; if(%s){'%(r,cond))
        for i,f in enumerate((fa,fb)):
            s.memo.append({}); s.sc+=1; me=s.sc; s.nv.append([]); s.st.append(me); s.out.append('@%d'%me); s.out.append('%s=%s;'%(r,f())); s.memo.pop(); s.st.pop(); s.out.append('}else{' if i==0 else '}')
        return r
    def code(s):
        o=[]
        for l in s.out:
            if l[0]=='@':
                L=s.nv[int(l[1:])]
                if L: a=len(nvt); nvt.extend(L); o.append('nv(%d,%d,x,y,z);'%(a,len(nvt)))
            else: o.append(l)
        return '\n'.join(o)
    def g(s,o):
        if not isinstance(o,(dict,str)): return F(o)
        k=json.dumps(o,sort_keys=True)
        if k in s.sub: return s.sub[k]
        r=s.look(k)
        if r: return r
        if isinstance(o,str): r=s.g(load('density_function',o)) 
        else: r=s.node(o)
        s.memo[-1][k]=r; return r
    def node(s,o):
        t=o['type'].split(':')[1]; g=s.g
        if t in('flat_cache','cache_2d','cache_once','interpolated','blend_density'): return g(o['argument'])
        if t=='blend_alpha': return '1.0'
        if t=='blend_offset': return '0.0'
        if t=='y': return 'y'
        if t=='add': a=g(o['argument1']); return s.t('%s+%s'%(a,g(o['argument2'])))
        if t=='mul':
            a=g(o['argument1'])
            if isinstance(o['argument1'],dict) and o['argument1']['type'].endswith('y_clamped_gradient'):
                return s.branch(a+'==0.0',lambda:'0.0',lambda:'%s*%s'%(a,g(o['argument2'])))
            return s.t('%s*%s'%(a,g(o['argument2'])))
        if t in('min','max'): a=g(o['argument1']); return s.t('%s(real(%s),real(%s))'%(t,a,g(o['argument2'])))
        if t=='abs': return s.t('abs(%s)'%g(o['argument']))
        if t=='square': a=g(o['argument']); return s.t('%s*%s'%(a,a))
        if t=='cube': a=g(o['argument']); return s.t('%s*%s*%s'%(a,a,a))
        if t in('half_negative','quarter_negative'): a=g(o['argument']); return s.t('%s>0.0?%s:%s*%s'%(a,a,a,'0.5' if t[0]=='h' else '0.25'))
        if t=='clamp': return s.t('clamp(%s,%s,%s)'%(g(o['input']),F(o['min']),F(o['max'])))
        if t=='y_clamped_gradient':
            if o['from_y']==-4064: return 'y'
            return s.t('ygrad(y,%s,%s,%s,%s)'%tuple(F(o[q]) for q in('from_y','to_y','from_value','to_value')))
        if t=='range_choice':
            a=g(o['input']); return s.branch('%s>=%s&&%s<%s'%(a,F(o['min_inclusive']),a,F(o['max_exclusive'])),lambda:g(o['when_in_range']),lambda:g(o['when_out_of_range']))
        if t=='noise':
            u=use(o['noise'],o['xz_scale'],o['y_scale'],o['xz_scale']); s.nv[s.st[-1]].append(u); return 'NV[%d]'%u
        if t=='shifted_noise':
            a=g(o['shift_x']);b=g(o['shift_z']); return s.t('noise(%s,x,0.0,z,%s,%s)'%(U(use(o['noise'],o['xz_scale'],0,o['xz_scale'])),a,b))
        if t=='shift_a': return s.t('4.0*noise(%s,x,0.0,z,0.0,0.0)'%U(use(o['argument'],.25,0,.25)))
        if t=='shift_b': return s.t('4.0*noise(%s,z,x,0.0,0.0,0.0)'%U(use(o['argument'],.25,.25,0,(2,0,-1))))
        if t=='spline': c=[g('minecraft:'+q) for q in CO]; return s.t(spline(o['spline']).replace('(c,e,r,f)','(%s)'%','.join(c)))
        if t=='old_blended_noise': return s.t('blended(x,y,z)')
        if t=='weird_scaled_sampler':
            a=g(o['input']); R=[(-.5,.75),(0,1),(.5,1.5),(None,2)] if o['rarity_value_mapper']=='type_1' else [(-.75,.5),(-.5,.75),(.5,1),(.75,2),(None,3)]
            s.n+=1; i='i%d'%s.n; s.out.append('int %s;real e%s;'%(i,i)); st=[]
            for j,(lim,e) in enumerate(R):
                u=use(o['noise'],1/e,1/e,1/e); st.append(uses[u][1]); n=uses[u][2]
                s.out.append(('else ' if j else '')+('if(%s<%s)'%(a,F(lim)) if lim is not None else '')+'{%s=%d;e%s=%s;}'%(i,uses[u][1],i,F(e)))
            return s.t('e%s*abs(noise(%s,%s+%d,x,y,z,0.0,0.0))'%(i,i,i,n))
        raise Exception(t)
J=lambda o:json.dumps(o,sort_keys=True)
ow='minecraft:overworld/'
R=load('noise_settings','overworld')['noise_router']
# blended noise permutations
tr=root.h('minecraft:terrain')
def legacy(n): return [improved(tr) for _ in range(n)]   # level[n-1] first => getOctaveNoise(i)=i-th created
bmin,bmax,bmain=legacy(16),legacy(16),legacy(8)
bl0=len(octs); XM=684.412*.25; YM=684.412*.125
for arr,n,dx,dy in((bmain,8,80,160),(bmin,16,1,1),(bmax,16,1,1)):
    for i in range(n): k=.5**i; octs.append((arr[i],XM/dx*k,YM/dy*k,XM/dx*k,1/k,k,(0,1,2),(1,1,1)))
# column pass
c=G({}); vals={}
for q in('continents','erosion','ridges','ridges_folded'): vals[q]=c.g(ow+q)
c.out.append('splAll(%s,%s,%s,%s);'%tuple(vals[q] for q in('continents','erosion','ridges','ridges_folded')))
jagn=load('density_function','overworld/sloped_cheese')
jm=jagn['argument1']['argument2']['argument']['argument1']['argument2']
off=c.g(ow+'offset'); fac=c.g(ow+'factor'); jj=c.g(jm)
col='void columnEval(real x,real z,int o){real y=0.0;\n'+c.code()+'\nCOL(o,0)=%s;COL(o,1)=%s;COL(o,2)=%s;COL(o,3)=%s;}\n'%(off,fac,jj,vals['erosion'])
sub={J(ow+'offset'):'COL(o,0)',J(ow+'factor'):'COL(o,1)',J(jm):'COL(o,2)'}
d=G(dict(sub)); r=d.g(R['initial_density_without_jaggedness'])
init='real initialDensity(int o,real y){\n'+d.code()+'\nreturn %s;}\n'%r
# corner channels
inter=[]
def find(o):
    if isinstance(o,str): 
        if o.startswith('minecraft:'): 
            try: find(load('density_function',o))
            except FileNotFoundError: pass
    elif isinstance(o,dict):
        if o.get('type')=='minecraft:interpolated': inter.append(o); return
        for k,v in o.items():
            if k!='type' and k!='noise': find(v)
find(R['final_density']); find(R['vein_toggle']); find(R['vein_ridged']); assert len(inter)==8,len(inter)
# order: main, noodle toggle/thick/a/b, vein toggle/a/b
main=[]
e=G(dict(sub)); 
body=''
for ch,o in enumerate(inter):
    q=G(dict(sub)); q.n=ch*1000
    # base_3d_noise and roughness are shared inside a channel by memo
    rr=q.g(o); body+='real corner%d(real x,real y,real z,int o){\n%s\nreturn %s;}\n'%(ch,q.code(),rr)
u=lambda n,sx,sy,div=(1,1,1):U(use(n,sx,sy,sx,(0,1,2),div))
defs='#define N_BARRIER %s\n#define N_FLOOD %s\n#define N_SPREAD %s\n#define N_LAVA %s\n#define BL0 %d\n'%(u('aquifer_barrier',1,.5),u('aquifer_fluid_level_floodedness',1,.67),
  u('aquifer_fluid_level_spread',1,.7142857142857143,(16,40,16)),u('aquifer_lava',1,1,(64,40,64)),bl0)
defs+='#define NSPL %d\n#define NUSE %d\n#define NVN %d\n#define NVTAB %s\n#define USTAB %s\n#define UETAB %s\n'%(len(spsrc),len(uses),len(nvt),','.join(map(str,nvt)),','.join(str(u[1]) for u in uses),','.join(str(u[1]+u[2]) for u in uses))
defs+='#define NOCT %d\n#define NPERM %d\n'%(len(octs),len(perms))
pre=open(S+'kern_pre.inc').read(); post=open(S+'kern_post.inc').read()
open(O+'gen_defs.h','w').write(defs)
import re
gl=[re.sub(r'sp(\d+)\(c,e,r,f\)',r'SV[\1]',x[:x.index('{')])*0+x[:x.index('{')]+re.sub(r'sp(\d+)\(c,e,r,f\)',r'SV[\1]',x[x.index('{'):]) for x in spsrc]
gls='real SV[NSPL];\n'+'\n'.join(gl)+'\nvoid splAll(real c,real e,real r,real f){'+''.join('SV[%d]=sp%d(c,e,r,f);'%(i,i) for i in range(len(gl)))+'}\n'
col=re.sub(r'\bsp(\d+)\(','SPL(\\1,',col)
nvs='void nv(int a,int b,real x,real y,real z){for(int i=a;i<b;i++){int u=NVT[i];NV[u]=noise(US[u],UE[u],x,y,z,0.0,0.0);}}\n'
open(O+'gen_kern.inc','w').write(pre+nvs+'#ifdef GPU\n#define SPL(i,c,e,r,f) SV[i]\n'+gls+'#else\n#define SPL(i,c,e,r,f) sp##i(c,e,r,f)\nvoid splAll(real,real,real,real){}\n'+'\n'.join(spsrc)+'\n#endif\n'+col+init+body+post)
aq=root.h('minecraft:aquifer').fork()
with open(O+'gen_tables.h','w') as f:
    f.write('static const unsigned char PERM8[NPERM][256]={%s};\n'%','.join('{%s}'%','.join(map(str,p[3])) for p in perms))
    f.write('static const double PO[NPERM][3]={%s};\n'%','.join('{%r,%r,%r}'%p[:3] for p in perms))
    f.write('struct Oct{int p;double sx,sy,sz,amp,k;int ax,ay,az;double dx,dy,dz;};\nstatic const Oct OCT[NOCT]={%s};\n'%',\n'.join('{%d,%r,%r,%r,%r,%r,%d,%d,%d,%r,%r,%r}'%(o[:6]+o[6]+o[7]) for o in octs))
    f.write('static const uint64_t AQLO=%dull,AQHI=%dull;\n'%(aq.lo,aq.hi))
print('octs',len(octs),'perms',len(perms),'splines',len(spsrc),[len(x) for x in(col,init,body)])
print([i['argument'].get('type') for i in inter])
