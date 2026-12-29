// Shared kernel: compiled as C++ (double) for the CPU and as GLSL (float) for the GPU.
real lerp1(real t,real a,real b){return a+t*(b-a);}
real smooth5(real t){return t*t*t*(t*(t*6.0-15.0)+10.0);}
real ygrad(real y,real y0,real y1,real a,real b){real t=(y-y0)/(y1-y0);return t<=0.0?a:(t>=1.0?b:a+t*(b-a));}
real grad(int h,real x,real y,real z){h&=15;real u=h<8?x:y;real v=h<4?y:((h==12||h==14)?x:z);return ((h&1)==0?u:-u)+((h&2)==0?v:-v);}
real perlin(int p,int i,int j,int k,real x,real y,real z,real ys){
 int a=PM(p,i),b=PM(p,i+1);int aa=PM(p,a+j),ab=PM(p,a+j+1),ba=PM(p,b+j),bb=PM(p,b+j+1);
 real u=smooth5(x),v=smooth5(ys),w=smooth5(z);
 real c0=lerp1(v,lerp1(u,grad(PM(p,aa+k),x,y,z),grad(PM(p,ba+k),x-1.0,y,z)),lerp1(u,grad(PM(p,ab+k),x,y-1.0,z),grad(PM(p,bb+k),x-1.0,y-1.0,z)));
 real c1=lerp1(v,lerp1(u,grad(PM(p,aa+k+1),x,y,z-1.0),grad(PM(p,ba+k+1),x-1.0,y,z-1.0)),lerp1(u,grad(PM(p,ab+k+1),x,y-1.0,z-1.0),grad(PM(p,bb+k+1),x-1.0,y-1.0,z-1.0)));
 return lerp1(w,c0,c1);}
real noise(int a,int b,real x,real y,real z,real hx,real hz){
 real s=0.0;
 for(int o=a;o<b;o++){
  real k=OF(o,7),px=OF(o,4)+x*OF(o,0)+hx*k,py=OF(o,5)+y*OF(o,1),pz=OF(o,6)+z*OF(o,2)+hz*k;
  real fx=floor(px),fy=floor(py),fz=floor(pz);
  s+=OF(o,3)*perlin(OI(o,0),OI(o,1)+int(fx),OI(o,2)+int(fy),OI(o,3)+int(fz),px-fx,py-fy,pz-fz,py-fy);}
 return s;}
real blendOct(int o,real x,real y,real z,real scale){
 real raw=y*OF(o,1);real px=OF(o,4)+x*OF(o,0),py=OF(o,5)+raw,pz=OF(o,6)+z*OF(o,2);
 real fx=floor(px),fy=floor(py),fz=floor(pz);real q=py-fy;real m=(raw>=0.0&&raw<q)?raw:q;
 real d=floor(m/scale+FEPS)*scale;
 return OF(o,3)*perlin(OI(o,0),OI(o,1)+int(fx),OI(o,2)+int(fy),OI(o,3)+int(fz),px-fx,q-d,pz-fz,q);}
real blended(real x,real y,real z){
 real m=0.0;for(int i=0;i<8;i++)m+=blendOct(BL0+i,x,y,z,8.0*OF(BL0+i,1));
 real t=(m/10.0+1.0)/2.0;real a=0.0,b=0.0;
 if(t<1.0)for(int i=8;i<24;i++)a+=blendOct(BL0+i,x,y,z,8.0*OF(BL0+i,1));
 if(t>0.0)for(int i=24;i<40;i++)b+=blendOct(BL0+i,x,y,z,8.0*OF(BL0+i,1));
 a/=512.0;b/=512.0;return (t<=0.0?a:(t>=1.0?b:a+t*(b-a)))/128.0;}
real hermite(real x,real l0,real l1,real v0,real v1,real d0,real d1){
 real t=(x-l0)/(l1-l0),a=d0*(l1-l0)-(v1-v0),b=-d1*(l1-l0)+(v1-v0);return lerp1(t,v0,v1)+t*(1.0-t)*lerp1(t,a,b);}
