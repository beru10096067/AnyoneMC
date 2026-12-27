layout(local_size_x=8,local_size_y=4) in;
void main(){ivec2 g=ivec2(gl_GlobalInvocationID.xy);if(g.x>=CN||g.y>=CN)return;int o=g.x*CN+g.y;
 columnEval(real((g.x-CMARG)*4),real((g.y-CMARG)*4),o);
 for(int i=0;i<4;i++)W[W_COL+o*4+i]=floatBitsToUint(CV[i]);
 W[W_PSL+o]=uint(surfaceEval(o));}
