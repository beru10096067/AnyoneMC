layout(local_size_x=16) in;
void main(){int c=int(gl_GlobalInvocationID.x);if(c>=NAQ)return;int l=c/(AQN*AQH)-1,n=(c/AQH)%AQN-1,m=c%AQH-7;int q=AQP(c);
 int x=l*16+(q&15),y=m*12+((q>>4)&15),z=n*16+((q>>8)&15);loadCol(colAt(x,z));W[W_AQS+c]=uint(aquiferStatus(x,y,z));}
