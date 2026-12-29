layout(local_size_x=16) in;
void main(){int c=int(gl_GlobalInvocationID.x);if(c>=NAQ)return;if(c<64)W[W_SKIP+c]=uint(skipAbove(c));int l=c/(AQN*AQH)-1,n=(c/AQH)%AQN-1,m=c%AQH-7;int q=AQP(c);
 int x=l*16+(q&15),y=m*12+((q>>4)&15),z=n*16+((q>>8)&15);int o=colAt(x,z);loadCol(o);bool a=deepDark(o,y),b=a;
 if(((x|z)&3)!=0&&deepNear(o,y)){columnEval(real(x),real(z),o);b=deepDark(o,y);}
 int s=aquiferStatus(x,y,z,a);W[W_AQS+c]=uint(s);W[W_AQS+NAQ+c]=uint(a==b?s:aquiferStatus(x,y,z,b));}
