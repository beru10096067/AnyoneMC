layout(local_size_x=4,local_size_y=8,local_size_z=1) in;
void main(){ivec3 g=ivec3(gl_GlobalInvocationID.xzy);g=ivec3(gl_GlobalInvocationID.x,gl_GlobalInvocationID.y,gl_GlobalInvocationID.z);
 if(g.x>=GX||g.y>=GY||g.z>=GX)return;int o=(g.x+CMARG)*CN+g.z+CMARG;loadCol(o);
 real x=real(g.x*4),y=real(g.y*8-64),z=real(g.z*4);int c=W_COR+((g.x*GX+g.z)*GY+g.y)*8;
 W[c]=floatBitsToUint(corner0(x,y,z,o));W[c+1]=floatBitsToUint(corner1(x,y,z,o));W[c+2]=floatBitsToUint(corner2(x,y,z,o));W[c+3]=floatBitsToUint(corner3(x,y,z,o));
 W[c+4]=floatBitsToUint(corner4(x,y,z,o));W[c+5]=floatBitsToUint(corner5(x,y,z,o));W[c+6]=floatBitsToUint(corner6(x,y,z,o));W[c+7]=floatBitsToUint(corner7(x,y,z,o));}
