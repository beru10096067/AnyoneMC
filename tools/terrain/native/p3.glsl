layout(local_size_x=4,local_size_y=8,local_size_z=1) in;
real K(int c,int ch){return uintBitsToFloat(W[c+ch]);}
real tri(int c,int ch,real u,real v,real w){int a=GY*8,b=GX*GY*8;
 real p=lerp1(v,K(c,ch),K(c+8,ch)),q=lerp1(v,K(c+b,ch),K(c+b+8,ch)),r=lerp1(v,K(c+a,ch),K(c+a+8,ch)),s=lerp1(v,K(c+a+b,ch),K(c+a+b+8,ch));
 return lerp1(w,lerp1(u,p,q),lerp1(u,r,s));}
void main(){int x=int(gl_GlobalInvocationID.x),yy=int(gl_GlobalInvocationID.y)+base,zw=int(gl_GlobalInvocationID.z);int y=yy-64;uint r=0u;
 int c=W_COR+(((x>>2)*GX+zw)*GY+(yy>>3))*8;real u=real(x&3)/4.0,v=real(yy&7)/8.0;
 for(int i=0;i<4;i++){int z=zw*4+i;real w=real(i)/4.0;
  real d=squeezeD(tri(c,0,u,v,w));real t=tri(c,1,u,v,w);
  if(t>=0.0)d=min(d,tri(c,2,u,v,w)+1.5*max(abs(tri(c,3,u,v,w)),abs(tri(c,4,u,v,w))));
  int s=substance(x,y,z,d);
  if(s==1&&y<=50&&y>=-60){if(veinEdge(y,tri(c,5,u,v,w))>=0.4&&max(abs(tri(c,6,u,v,w)),abs(tri(c,7,u,v,w)))<0.08)s=4;}
  r|=uint(s)<<uint(i*8);}
 OUTB[(yy*128+x)*32+zw]=r;}
