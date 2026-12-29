// このスマホのGPUで地形を正しく、CPUより速く計算できるかを調べる。GPUドライバーの不具合で落ちても
// サーバーを巻き込まないよう、サーバーとは別のプロセスで動かす。使ってよければ「gpu 名前」と出して 0 で終わる。
#include "terrain.h"
#include <stdlib.h>
int main(){
 uint64_t lo,hi;seedRoot(42,lo,hi);setRoot(lo,hi);
 static Gpu g;if(!g.init()){printf("cpu init %s\n",g.err.c_str());return 1;}
 // CPUで動く代用のドライバーは、C++版より遅いので使わない（PCでの確認用に環境変数で許す）
 if(g.pr.deviceType==VK_PHYSICAL_DEVICE_TYPE_CPU&&!getenv("ANYONE_TERRAIN_SOFT")){printf("cpu software %s\n",g.pr.deviceName);return 1;}
 constexpr size_t N=OUT_WORDS*4;std::vector<uint8_t> a(N),b(N);double tg=0,tc=0;size_t bad=0;Kern k;
 const int64_t at[3][2]={{0,0},{100096,-50048},{-20000000/128*128,13000064}};
 for(int i=0;i<3;i++){
  double t=now();if(!g.submit(i&1,at[i][0],at[i][1])||!g.fetch(i&1,a.data())){printf("cpu run %s\n",g.err.c_str());return 1;}
  if(i)tg+=now()-t;t=now();k.run(at[i][0],at[i][1],b.data());if(i)tc+=now()-t;
  for(size_t j=0;j<N;j++)bad+=a[j]!=b[j];}
 if(bad>48){printf("cpu mismatch %zu %s\n",bad,g.pr.deviceName);return 1;}
 if(tg>tc/3){printf("cpu slow %.0f/%.0fms %s\n",tg*500,tc*500,g.pr.deviceName);return 1;}
 printf("gpu %.0f/%.0fms %s\n",tg*500,tc*500,g.pr.deviceName);return 0;}
