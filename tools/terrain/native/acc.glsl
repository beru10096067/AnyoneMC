int PM(int p,int i){i&=255;return int((T[p*64+(i>>2)]>>uint((i&3)*8))&255u);}
#define OI(o,k) int(T[T_OI+(o)*4+(k)])
#define OF(o,k) uintBitsToFloat(T[T_OF+(o)*8+(k)])
#define AQP(c) int(T[T_AQP+(c)])
#define RULE int(T[T_RULE])
#define PSL(c) int(W[W_PSL+(c)])
#define AQS(c) int(W[W_AQS+(c)])
#define SKIP(c) int(W[W_SKIP+(c)])
real CV[4];
#define COL(o,k) CV[k]
void loadCol(int o){for(int i=0;i<4;i++)CV[i]=uintBitsToFloat(W[W_COL+o*4+i]);}
bool bHave=false;real bVal=0.0;
real noise(int a,int b,real x,real y,real z,real hx,real hz);
void barrierReset(){bHave=false;}
real barrierNoise(int x,int y,int z){if(!bHave){bVal=noise(N_BARRIER,real(x),real(y),real(z),0.0,0.0);bHave=true;}return bVal;}
const int NVT[NVN]=int[NVN](NVTAB);const int US[NUSE]=int[NUSE](USTAB);const int UE[NUSE]=int[NUSE](UETAB);
real NV[NUSE];
